package com.t3tools.peer.ui

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.viewModelScope
import com.t3tools.peer.data.PeerStore
import com.t3tools.peer.data.ServerPairing
import com.t3tools.peer.model.AgentApproval
import com.t3tools.peer.model.AgentQuestion
import com.t3tools.peer.model.AgentQuestionOption
import com.t3tools.peer.model.BranchRef
import com.t3tools.peer.model.ChatLine
import com.t3tools.peer.model.ChatRole
import com.t3tools.peer.model.ComposerDispatch
import com.t3tools.peer.model.FollowUp
import com.t3tools.peer.model.FollowUpBehavior
import com.t3tools.peer.model.PeerAppearance
import com.t3tools.peer.model.PeerFile
import com.t3tools.peer.model.PeerFiles
import com.t3tools.peer.model.PeerParsing
import com.t3tools.peer.model.PeerSearch
import com.t3tools.peer.model.PeerThreadState
import com.t3tools.peer.model.PhotoAttachment
import com.t3tools.peer.model.Photos
import com.t3tools.peer.model.ProjectChoice
import com.t3tools.peer.model.QueuedRun
import com.t3tools.peer.model.StoredAttachment
import com.t3tools.peer.model.ThreadAttention
import com.t3tools.peer.model.SubagentSummary
import com.t3tools.peer.model.ThreadActivity
import com.t3tools.peer.model.ThreadActivityRow
import com.t3tools.peer.model.ThreadAlert
import com.t3tools.peer.model.ThreadListRow
import com.t3tools.peer.model.ThreadMessageMatch
import com.t3tools.peer.model.ThreadState
import com.t3tools.peer.model.ThreadSummary
import com.t3tools.peer.model.distinguishingPaths
import com.t3tools.peer.model.orderListedThreads
import com.t3tools.peer.model.threadKey
import com.t3tools.peer.model.projectChoices
import com.t3tools.peer.net.PeerEndpoint
import com.t3tools.peer.net.PeerEndpoints
import com.t3tools.peer.net.PeerException
import com.t3tools.peer.net.PeerService
import com.t3tools.peer.net.PeerSession
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class PeerScreen { CONNECT, THREADS, THREAD }

/** How long the app waits for the user to stop typing before it asks the server. */
private const val SEARCH_DEBOUNCE_MS = 250L

/** How long a notice stays on the screen before it goes away. */
private const val NOTICE_MS = 5_000L

class PeerViewModel(application: Application) : AndroidViewModel(application) {
  private val store = PeerStore(application)

  var screen by mutableStateOf(PeerScreen.CONNECT)
    private set
  var serverInput by mutableStateOf(store.lastServerInput)
  var codeInput by mutableStateOf("")
  var connecting by mutableStateOf(false)
    private set
  var error by mutableStateOf<String?>(null)
    private set
  var environmentLabel by mutableStateOf("")
    private set
  var threads by mutableStateOf(emptyList<ThreadSummary>())
    private set
  /** Every thread the server knows, including the ones that live inside a parent. */
  private var knownThreads = emptyMap<String, ThreadSummary>()

  /**
   * The threads the agent is working in or waiting on.
   *
   * The card in the notification shade says this, and it is how the user knows
   * the app is still listening while it is in the background.
   */
  var activityRows by mutableStateOf(emptyList<ThreadActivityRow>())
    private set
  var openThread by mutableStateOf<ThreadSummary?>(null)
    private set
  var lines by mutableStateOf(emptyList<ChatLine>())
    private set
  /** The other agents working inside the open thread. */
  var subagents by mutableStateOf(emptyList<SubagentSummary>())
    private set
  /** Whether the list of subagents is folded away. */
  var subagentsCollapsed by mutableStateOf(false)
    private set

  /** The branch of the open thread, and the branches it can move to. */
  var branches by mutableStateOf(emptyList<BranchRef>())
    private set
  var branchSheetVisible by mutableStateOf(false)
    private set
  var composer by mutableStateOf("")
    private set
  var appearance by mutableStateOf(store.appearance)
  var settingsVisible by mutableStateOf(false)
  /** The photo the user picked, waiting to go with the next message. */
  var pendingPhoto by mutableStateOf<PhotoAttachment?>(null)
    private set
  /** The file the user picked, waiting to go with the next message. */
  var pendingFile by mutableStateOf<PeerFile?>(null)
    private set
  /** What the user has written for the question the agent asked. */
  var questionDraft by mutableStateOf("")
    private set
  /** What the user is searching for. */
  var searchQuery by mutableStateOf("")
    private set
  /** The project the list is narrowed to, or null for every project. */
  var selectedProjectId by mutableStateOf<String?>(null)
    private set
  /** The groups the reader folded away in the list. */
  var collapsedGroups by mutableStateOf(store.collapsedGroups)
    private set
  /** What happens to a message sent while the agent is working. */
  var followUpBehavior by mutableStateOf(store.followUpBehavior)
    private set
  /** Whether the sheet with the messages that wait is open. */
  var queueSheetVisible by mutableStateOf(false)
    private set
  /** Whether the sheet that starts a new thread is open. */
  var newThreadVisible by mutableStateOf(false)
    private set
  /** What the user writes for the new thread. */
  var newThreadText by mutableStateOf("")
    private set
  /** The project the new thread belongs to. */
  var newThreadProjectId by mutableStateOf<String?>(null)
    private set
  /** Whether the app posts a notification when the agent needs the user. */
  var notificationsEnabled by mutableStateOf(store.notificationsEnabled)
    private set
  /** A short notice about what just happened. */
  var notice by mutableStateOf<String?>(null)
    private set

  /** The servers the app follows, and the connection to each. */
  private var connections = emptyMap<String, ServerConnection>()
  private var threadStream: Int? = null
  /** The session the open thread's stream belongs to. */
  private var threadStreamSession: PeerSession? = null
  /** The reconnects that are waiting, by the server they are for. */
  private var reconnects = emptyMap<String, Job>()
  private var reconnectAttempts = 0
  private var connectionGeneration = 0
  private var appliedLink: String? = null
  private var threadState = PeerThreadState()
  private val pendingSends = mutableListOf<PendingSend>()
  /** The names of each server's projects, by the server that named them. */
  private var projectTitlesByEnvironment = emptyMap<String, Map<String, String>>()
  /** Where each server's projects live, by the server that knows. */
  private var projectRootsByEnvironment = emptyMap<String, Map<String, String>>()
  /** The threads each server has put away, by the server that holds them. */
  private var archivedByEnvironment = emptyMap<String, Set<String>>()
  /** The messages the server found for the search. */
  private var messageMatches by mutableStateOf(emptyList<ThreadMessageMatch>())
  private var searchJob: Job? = null
  private var noticeJob: Job? = null
  private var undoAction: (() -> Unit)? = null
  /** The thread the app should open once the list arrives. */
  private var wantedThreadId: String? = null

  /** One server the app follows. */
  private class ServerConnection(
    val pairing: ServerPairing,
    val session: PeerSession,
    /** The server's own name for the environment, or its address when it has none. */
    val environmentId: String,
    /**
     * What tells this connection from the one that replaced it.
     *
     * A socket that closes after its connection was replaced must not take the
     * new one down with it.
     */
    val token: Any,
  )

  /** A message the phone sent, waiting for the server to take it. */
  private class PendingSend(val messageId: String, val line: ChatLine)

  /** The servers the app is paired with. */
  var pairedServers by mutableStateOf(store.pairings)
    private set

  init {
    // The alerts the app posted before it was closed are still on the screen.
    PeerNotifications.restore(getApplication())
    // A saved session lets the app come back on its own, on every server it
    // was paired with.
    if (pairedServers.isNotEmpty()) {
      connectAll()
    }
  }

  /** The names of every server's projects, gathered together. */
  private val projectTitles: Map<String, String>
    get() = projectTitlesByEnvironment.values.fold(emptyMap()) { all, titles -> all + titles }

  /** Where every server's projects live, gathered together. */
  private val projectRoots: Map<String, String>
    get() = projectRootsByEnvironment.values.fold(emptyMap()) { all, roots -> all + roots }

  /** The threads every server has put away, gathered together. */
  private val archivedThreadIds: Set<String>
    get() = archivedByEnvironment.values.flatten().toSet()

  /** The connection that owns a thread, so the right server is asked. */
  private fun sessionFor(thread: ThreadSummary): PeerSession? =
    connections[thread.environmentId]?.session

  /** The names of the servers the app is connected to. */
  private fun refreshEnvironmentLabel() {
    environmentLabel = connections.values.joinToString(" · ") { it.session.environmentLabel }
  }

  /** The servers the app follows, and what each of them calls itself. */
  val environments: List<String>
    get() = connections.values.map { it.session.environmentLabel }

  /**
   * The projects the list can be narrowed to, by name.
   *
   * The list comes from the server rather than from the threads on screen, so a
   * project keeps its place in the filter even when every one of its threads is
   * put away or belongs to a subagent.
   */
  val projects: List<ProjectChoice>
    get() = projectChoices(projectTitles, projectRoots, threads)

  /**
   * The part of each project's path that tells it from the others with the same
   * name, so a chip says which checkout it is.
   */
  val projectPaths: Map<String, String>
    get() = distinguishingPaths(projects)

  /**
   * The threads the list shows. A search puts the threads whose own text matches
   * first, and the ones a message matched after them.
   */
  val threadRows: List<ThreadListRow>
    get() {
      // The name of the server is only worth showing when there is more than
      // one, so a phone that follows a single server does not repeat it.
      val many = connections.size > 1
      val scoped =
        threads
          .filter { selectedProjectId == null || it.projectId == selectedProjectId }
          .map { if (many) it else it.copy(environmentLabel = "") }
      return PeerSearch.rows(scoped, PeerSearch.fold(searchQuery), messageMatches)
    }

  /** The threads that are waiting for the user to answer something. */
  val attentionCount: Int
    get() = threads.count { it.needsAttention }

  /**
   * The run that is working right now, if there is one.
   *
   * Everything the thread holds is published as state: the screen reads these
   * values while it draws, so a plain getter would never redraw it.
   */
  var activeRun by mutableStateOf<QueuedRun?>(null)
    private set

  /** Whether the thread has a run that is still working. */
  var isBusy by mutableStateOf(false)
    private set

  /** The messages that wait for a run, in the order the queue holds them. */
  var queuedRuns by mutableStateOf(emptyList<QueuedRun>())
    private set

  /** Whether the queue is held, so nothing starts it on its own. */
  var queueIsHeld by mutableStateOf(false)
    private set

  /** The question the agent is waiting on, when it has not been answered yet. */
  var pendingQuestion by mutableStateOf<AgentQuestion?>(null)
    private set

  /** The approval the agent is waiting on, when it has not been answered yet. */
  var pendingApproval by mutableStateOf<AgentApproval?>(null)
    private set

  /** The requests the app has answered, so a question is not asked twice. */
  var answeredRequestIds by mutableStateOf(emptySet<String>())
    private set

  /** The words a queued message will run. */
  fun queuedText(run: QueuedRun): String = threadState.queuedText(run)

  /**
   * The mode the send button uses.
   *
   * A permission that is waiting changes the mode: a plain send would decline the
   * permission and send the agent somewhere else, so the message steers instead.
   */
  var sendMode by mutableStateOf(ComposerDispatch.AUTO)
    private set

  /**
   * The mode a send uses.
   *
   * A permission that is waiting steers, the way the official app steers, so the
   * message reaches the waiting turn instead of declining what it asked for.
   */
  private fun modeFor(alternate: Boolean): ComposerDispatch {
    val behavior = if (pendingApproval != null) FollowUpBehavior.STEER else followUpBehavior
    return FollowUp.resolve(
      running = threadState.isBusy,
      canSteer = !threadState.activeRunIsCompaction,
      behavior = behavior,
      alternate = alternate,
    )
  }

  /** What the user has written for the question. */
  fun updateQuestionDraft(value: String) {
    questionDraft = value
  }

  /** Fills the answer box with one of the options the agent offered. */
  fun chooseOption(question: AgentQuestion, option: AgentQuestionOption) {
    questionDraft = option.value
  }

  /** Sends the answer the agent is waiting for. */
  fun answerQuestion() {
    val thread = openThread ?: return
    val question = pendingQuestion ?: return
    val answer = questionDraft.trim()
    if (answer.isEmpty()) return
    questionDraft = ""
    threadState.markAnswered(question.requestId)
    viewModelScope.launch {
      try {
        sessionFor(thread)?.respondToRequest(thread.id, question.requestId, mapOf(question.id to answer))
      } catch (failure: Exception) {
        error = failure.message ?: "Could not answer the agent."
      }
    }
    publishThreadState()
    clearAlert(thread.id)
  }

  /** Answers a permission the agent asked for. */
  fun respondToApproval(decision: String) {
    val thread = openThread ?: return
    val approval = pendingApproval ?: return
    threadState.markAnswered(approval.requestId)
    viewModelScope.launch {
      try {
        sessionFor(thread)?.respondToApproval(thread.id, approval.requestId, decision)
      } catch (failure: Exception) {
        error = failure.message ?: "Could not answer the agent."
      }
    }
    publishThreadState()
    clearAlert(thread.id)
  }

  /** Folds the list of subagents away, or opens it again. */
  fun toggleSubagents() {
    threadState.toggleSubagents()
    subagentsCollapsed = threadState.subagentsCollapsed
    subagents = threadState.visibleSubagents
  }

  /** Narrows the list to one project, or back to every project. */
  fun selectProject(projectId: String?) {
    selectedProjectId = projectId
  }

  /** Folds a group of the list away, or opens it again. */
  fun toggleGroup(state: ThreadState) {
    collapsedGroups =
      if (state in collapsedGroups) collapsedGroups - state else collapsedGroups + state
    storeInBackground { store.collapsedGroups = collapsedGroups }
  }

  /** Keeps a server's session, and shows it in the list of servers. */
  private fun rememberPairing(pairing: ServerPairing) {
    pairedServers = pairedServers.filterNot { it.serverInput == pairing.serverInput } + pairing
    storeInBackground { store.rememberPairing(pairing.serverInput, pairing.bearerToken) }
  }

  /**
   * Writes to the store off the screen.
   *
   * The store keeps its secrets in encrypted preferences, and writing those is
   * slow enough to hold the screen up when the disk is busy. The writes go one
   * after another, so the last one is the one that stays.
   */
  private fun storeInBackground(write: () -> Unit) {
    viewModelScope.launch(storeDispatcher) { write() }
  }

  /** One thread for the writes, so they keep their order. */
  private val storeDispatcher = Dispatchers.IO.limitedParallelism(1)

  /**
   * Sets what the user is searching for. The thread's own text is matched here,
   * over the threads the app already lists; the server is asked for the messages
   * that match, because the server owns them.
   */
  fun updateSearchQuery(value: String) {
    searchQuery = value
    searchJob?.cancel()
    if (!PeerSearch.isSearchable(value)) {
      messageMatches = emptyList()
      return
    }
    val query = PeerSearch.forServer(value)
    searchJob = viewModelScope.launch {
      delay(SEARCH_DEBOUNCE_MS)
      val live = connections.values.map { it.session }
      if (live.isEmpty()) return@launch
      try {
        val matches = live.flatMap { it.searchMessages(query) }
        if (searchQuery.trim() == query) messageMatches = matches
      } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        // A search that fails leaves the titles, which the app already knows.
      }
    }
  }

  fun dismissError() {
    error = null
  }

  fun chooseAppearance(value: PeerAppearance) {
    appearance = value
    storeInBackground { store.appearance = value }
  }

  /** Sets what the user is writing, and keeps the words for the thread. */
  fun updateComposer(value: String) {
    composer = value
    openThread?.let { thread -> storeInBackground { store.setDraftFor(thread.id, value) } }
  }

  /** Sets what happens to a message sent while the agent is working. */
  fun chooseFollowUpBehavior(value: FollowUpBehavior) {
    followUpBehavior = value
    storeInBackground { store.followUpBehavior = value }
  }

  /** Turns the notifications on or off. */
  fun chooseNotifications(enabled: Boolean) {
    notificationsEnabled = enabled
    storeInBackground { store.notificationsEnabled = enabled }
  }

  fun showSettings() {
    settingsVisible = true
  }

  fun hideSettings() {
    settingsVisible = false
  }

  /** Opens the branch picker and asks the host what the project has. */
  fun showBranches() {
    branchSheetVisible = true
    loadBranches()
  }

  fun hideBranches() {
    branchSheetVisible = false
  }

  /** Moves the checkout of the open thread to another branch. */
  fun switchBranch(ref: BranchRef) {
    val thread = openThread ?: return
    val checkout = checkoutOf(thread, ref) ?: return
    viewModelScope.launch {
      try {
        val session = sessionFor(thread) ?: return@launch
        val switched = session.switchRef(checkout, ref.name)
        // The thread follows the checkout it runs in.
        session.updateThreadBranch(thread.id, switched, worktreeFor(thread, ref))
        openThread = openThread?.copy(branch = switched)
        branches = branches.map { it.copy(current = it.name == switched) }
        branchSheetVisible = false
      } catch (failure: Exception) {
        error = failure.message ?: "Could not change the branch."
      }
    }
  }

  private fun loadBranches() {
    val thread = openThread ?: return
    val checkout = checkoutOf(thread, null) ?: return
    viewModelScope.launch {
      try {
        branches = sessionFor(thread)?.listRefs(checkout) ?: return@launch
      } catch (failure: Exception) {
        error = failure.message ?: "Could not read the branches."
      }
    }
  }

  /**
   * Where the switch happens: a branch that lives in a worktree of its own
   * is moved there, so the project's checkout is left alone.
   */
  private fun checkoutOf(thread: ThreadSummary, ref: BranchRef?): String? {
    val projectRoot = projectRoots[thread.projectId].orEmpty()
    val refWorktree = ref?.worktreePath.orEmpty()
    if (refWorktree.isNotEmpty() && refWorktree != projectRoot) return refWorktree
    return thread.worktreePath.ifEmpty { projectRoot }.ifEmpty { null }
  }

  /** The worktree the thread should point at after the switch, if it changes. */
  private fun worktreeFor(thread: ThreadSummary, ref: BranchRef): String? {
    val projectRoot = projectRoots[thread.projectId].orEmpty()
    val refWorktree = ref.worktreePath
    if (refWorktree.isEmpty() || refWorktree == projectRoot) return null
    return refWorktree
  }

  /**
   * Takes a pairing link from a deep link or the clipboard. The link carries
   * the server address and the one-time code.
   */
  fun applyPairingLink(link: String) {
    if (link == appliedLink) return
    appliedLink = link
    val pairingUrl = runCatching { android.net.Uri.parse(link).getQueryParameter("pairingUrl") }
      .getOrNull()
    val target = pairingUrl?.takeIf { it.isNotBlank() } ?: link
    val endpoint = PeerEndpoints.parse(target, "") ?: return
    if (endpoint.code.isBlank()) return
    serverInput = endpoint.httpBaseUrl
      .removePrefix("https://")
      .removePrefix("http://")
    codeInput = endpoint.code
    connect()
  }

  fun connect() {
    for (job in reconnects.values) job.cancel()
    reconnects = emptyMap()
    val endpoint = PeerEndpoints.parse(serverInput, codeInput)
    if (endpoint == null) {
      error = "Enter the server address, for example 192.168.1.20:3923."
      return
    }
    if (endpoint.code.isBlank() && store.tokenFor(endpoint.httpBaseUrl).isNullOrBlank()) {
      error = "Enter the pairing code from `t3 pair` on the host."
      return
    }
    connectAll(endpoint)
  }

  /**
   * Opens a connection to every server the app follows, and to the one the user
   * just named.
   *
   * The phone can follow more than one server, so the threads of all of them
   * are in one list, the way the desktop app has them.
   */
  private fun connectAll(extra: PeerEndpoint? = null) {
    connecting = true
    error = null
    // The service keeps the connection alive while the app is in the background,
    // so the agent's work reaches the phone either way.
    startService()
    viewModelScope.launch {
      if (extra != null) openSession(extra)
      for (pairing in pairedServers) {
        if (extra != null && pairing.serverInput == extra.httpBaseUrl) continue
        val endpoint = PeerEndpoints.parse(pairing.serverInput, "") ?: continue
        openSession(endpoint)
      }
      connecting = false
      screen = PeerScreen.THREADS
    }
  }

  /**
   * Forgets one server, and the session it granted.
   *
   * Its threads go out of the list with it.
   */
  fun forgetPairing(serverInput: String) {
    pairedServers = pairedServers.filterNot { it.serverInput == serverInput }
    storeInBackground { store.forgetPairing(serverInput) }
    val connection = connections.values.firstOrNull { it.pairing.serverInput == serverInput }
    if (connection != null) {
      connection.session.close()
      connections = connections - connection.environmentId
      knownThreads = knownThreads.filterKeys { !it.startsWith("${connection.environmentId}:") }
      archivedByEnvironment = archivedByEnvironment - connection.environmentId
      rebuildThreadList()
      publishActivity()
    }
  }

  fun disconnect() {
    for (job in reconnects.values) job.cancel()
    reconnects = emptyMap()
    connectionGeneration += 1
    closeThreadStream()
    for (connection in connections.values) connection.session.close()
    connections = emptyMap()
    threads = emptyList()
    knownThreads = emptyMap()
    archivedByEnvironment = emptyMap()
    openThread = null
    clearThread()
    environmentLabel = ""
    screen = PeerScreen.CONNECT
    activityRows = emptyList()
    PeerNotifications.clearAlerts(getApplication<Application>())
    stopService()
  }

  /**
   * Drops the sessions the hosts granted, so the app stops reconnecting on its own and
   * needs new pairing codes.
   */
  fun forgetServers() {
    disconnect()
    pairedServers = emptyList()
    storeInBackground { store.forgetSession() }
  }

  fun openThread(thread: ThreadSummary) {
    threadState.forgetAnswers()
    questionDraft = ""
    openThread = thread
    clearThread()
    composer = store.draftFor(thread.id)
    screen = PeerScreen.THREAD
    // The user is looking at this thread now, so its alert has said what it had
    // to say.
    clearAlert(thread.id)
    closeThreadStream()
    val session = sessionFor(thread)
    threadStream = session?.subscribeThread(thread.id, ::onThreadItem)
    threadStreamSession = session
    viewModelScope.launch {
      try {
        sessionFor(thread)?.visitThread(thread.id)
      } catch (_: Exception) {
        // Reading a thread does not need the server to accept the visit.
      }
    }
  }

  /** Opens a thread the app knows the id of, once the list has it. */
  fun openThreadById(threadId: String) {
    wantedThreadId = threadId
    val thread = knownThreads.values.firstOrNull { it.id == threadId }
    if (thread != null) {
      wantedThreadId = null
      openThread(thread)
    }
  }

  /** Leaves the thread and shows the list again, the way the back button does. */
  fun backToThreads() {
    openThread = null
    clearThread()
    screen = PeerScreen.THREADS
    closeThreadStream()
  }

  /** Forgets the thread the app was showing. */
  private fun clearThread() {
    threadState = PeerThreadState()
    pendingSends.clear()
    lines = emptyList()
    subagents = emptyList()
    activeRun = null
    isBusy = false
    queuedRuns = emptyList()
    queueIsHeld = false
    pendingQuestion = null
    pendingApproval = null
    answeredRequestIds = emptySet()
    sendMode = ComposerDispatch.AUTO
    composer = ""
    pendingPhoto = null
    pendingFile = null
    questionDraft = ""
  }

  /** The old thread must stop streaming, or its items land in the new one. */
  private fun closeThreadStream() {
    threadStream?.let { id -> threadStreamSession?.unsubscribe(id) }
    threadStream = null
    threadStreamSession = null
    threadStream = null
  }

  /**
   * Sends what the user wrote.
   *
   * @param alternate whether the user asked for the other mode for this message.
   */
  fun send(alternate: Boolean = false) {
    val text = composer.trim()
    val thread = openThread ?: return
    val photo = pendingPhoto
    val file = pendingFile
    if (text.isEmpty() && photo == null && file == null) return
    val mode = modeFor(alternate)
    val messageId = UUID.randomUUID().toString()
    val line =
      ChatLine(
        id = "local:$messageId",
        role = ChatRole.USER,
        text = text,
        streaming = false,
        sending = true,
        attachments =
          listOfNotNull(
            photo?.let { StoredAttachment(id = "", name = it.name, mimeType = it.mimeType, sizeBytes = it.sizeBytes) },
            file?.let { StoredAttachment(id = "", name = it.name, mimeType = it.mimeType, sizeBytes = it.sizeBytes) },
          ),
      )
    pendingSends += PendingSend(messageId, line)
    updateComposer("")
    pendingPhoto = null
    pendingFile = null
    publishThreadState()
    viewModelScope.launch {
      try {
        val session = sessionFor(thread) ?: throw PeerException("The connection to the server is gone.")
        val stored = storeAttachments(session, thread.id, messageId, photo, file)
        session.sendMessage(
          threadId = thread.id,
          text = text,
          attachments = stored,
          messageId = messageId,
          dispatchMode = FollowUp.dispatchMode(mode),
          deliveryIntent = FollowUp.deliveryIntent(mode),
        )
      } catch (failure: Exception) {
        pendingSends.removeAll { it.messageId == messageId }
        publishThreadState()
        updateComposer(text)
        error = failure.message ?: "Could not send the message."
      }
    }
  }

  /**
   * Stores what the user attached, so the message carries the attachment the
   * server gave back rather than the photo or the file itself.
   */
  private suspend fun storeAttachments(
    session: PeerSession,
    threadId: String,
    messageId: String,
    photo: PhotoAttachment?,
    file: PeerFile?,
  ): List<StoredAttachment> {
    val stored = mutableListOf<StoredAttachment>()
    if (photo != null) {
      session.persistAttachment(threadId, messageId, photo)?.let { stored += it }
    }
    if (file != null) {
      session.uploadAttachment(threadId, messageId, file)?.let { stored += it }
    }
    return stored
  }

  /** Stops the run that is working, and holds the queue so nothing restarts it. */
  fun stopRun() {
    val thread = openThread ?: return
    val run = threadState.activeRun ?: return
    viewModelScope.launch {
      try {
        sessionFor(thread)?.interruptRun(thread.id, run.id)
        showNotice("Stopping. The messages that wait stay waiting.")
      } catch (failure: Exception) {
        error = failure.message ?: "Could not stop the agent."
      }
    }
  }

  /** Releases the queue, so the messages that wait start again. */
  fun resumeQueue() {
    val thread = openThread ?: return
    viewModelScope.launch {
      try {
        sessionFor(thread)?.resumeQueue(thread.id)
        showNotice("The queue is running again.")
      } catch (failure: Exception) {
        error = failure.message ?: "Could not resume the queue."
      }
    }
  }

  /** Opens the sheet with the messages that wait. */
  fun showQueue() {
    queueSheetVisible = true
  }

  fun hideQueue() {
    queueSheetVisible = false
  }

  /** Takes a queued message out of the queue. */
  fun cancelQueuedRun(run: QueuedRun) {
    val thread = openThread ?: return
    viewModelScope.launch {
      try {
        sessionFor(thread)?.cancelQueuedRun(thread.id, run.id)
        showNotice("The message was taken out of the queue.")
      } catch (failure: Exception) {
        error = failure.message ?: "Could not remove the message."
      }
    }
  }

  /** Changes what a queued message says. */
  fun editQueuedRun(run: QueuedRun, text: String) {
    val thread = openThread ?: return
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return
    viewModelScope.launch {
      try {
        sessionFor(thread)?.editQueuedRun(thread.id, run.id, trimmed)
        showNotice("The queued message was changed.")
      } catch (failure: Exception) {
        error = failure.message ?: "Could not change the message."
      }
    }
  }

  /**
   * Sends a queued message now: on its own when nothing is working, and into the
   * turn that is working otherwise.
   */
  fun sendQueuedNow(run: QueuedRun) {
    val thread = openThread ?: return
    viewModelScope.launch {
      try {
        val session = sessionFor(thread) ?: return@launch
        val active = threadState.activeRun
        if (active == null) {
          session.startQueuedRun(thread.id, run.id)
        } else {
          session.promoteQueuedRun(thread.id, run.id, active.id)
        }
        showNotice("The message is on its way.")
      } catch (failure: Exception) {
        error = failure.message ?: "Could not send the message."
      }
    }
  }

  /** Opens the sheet that starts a new thread. */
  fun showNewThread() {
    newThreadVisible = true
    newThreadText = ""
    newThreadProjectId = selectedProjectId ?: threads.firstOrNull()?.projectId
  }

  fun hideNewThread() {
    newThreadVisible = false
  }

  /** Sets what the new thread says. */
  fun updateNewThreadText(value: String) {
    newThreadText = value
  }

  /** Sets the project the new thread belongs to. */
  fun selectNewThreadProject(projectId: String) {
    newThreadProjectId = projectId
  }

  /** Starts a new thread with what the user wrote. */
  fun startNewThread() {
    val text = newThreadText.trim()
    val projectId = newThreadProjectId ?: return
    if (text.isEmpty()) return
    val environment = environmentForProject(projectId)
    val template = threads.firstOrNull { it.projectId == projectId && it.environmentId == environment }
    if (template?.modelSelection == null) {
      error = "This project has no thread to take the model from yet. Open one first."
      return
    }
    viewModelScope.launch {
      try {
        val session =
          sessionForEnvironment(environmentForProject(projectId))
            ?: throw PeerException("The connection to the server is gone.")
        val threadId =
          session.launchThread(
            projectId = projectId,
            title = text.take(60),
            text = text,
            modelSelection = template?.modelSelection,
            runtimeMode = template?.runtimeMode.orEmpty(),
            interactionMode = template?.interactionMode.orEmpty(),
            branch = template?.branch?.ifEmpty { null },
          )
        newThreadVisible = false
        if (threadId != null) {
          showNotice("The thread was started.")
          openThreadById(threadId)
        }
      } catch (failure: Exception) {
        error = failure.message ?: "Could not start the thread."
      }
    }
  }

  /** Puts a thread away, and takes it back out again. */
  fun setThreadArchived(thread: ThreadSummary, archived: Boolean) {
    viewModelScope.launch {
      try {
        sessionFor(thread)?.setThreadArchived(thread.id, archived)
        showNotice(if (archived) "The thread was put away." else "The thread is back.")
        if (archived) {
          threads = threads.filterNot { it.id == thread.id }
        }
      } catch (failure: Exception) {
        error = failure.message ?: "Could not change the thread."
      }
    }
  }

  /** Gives a thread a new name. */
  fun renameThread(thread: ThreadSummary, title: String) {
    val trimmed = title.trim()
    if (trimmed.isEmpty()) return
    viewModelScope.launch {
      try {
        sessionFor(thread)?.renameThread(thread.id, trimmed)
        threads = threads.map { if (it.id == thread.id) it.copy(title = trimmed) else it }
        if (openThread?.id == thread.id) openThread = openThread?.copy(title = trimmed)
        showNotice("The thread was renamed.")
      } catch (failure: Exception) {
        error = failure.message ?: "Could not rename the thread."
      }
    }
  }

  /** Removes a thread, and says so in a way the user can take back. */
  fun deleteThread(thread: ThreadSummary) {
    val removed = thread
    threads = threads.filterNot { it.id == thread.id }
    viewModelScope.launch {
      try {
        sessionFor(thread)?.deleteThread(thread.id)
        showNotice("The thread was deleted.", undo = {
          viewModelScope.launch {
            runCatching { sessionFor(removed)?.setThreadArchived(removed.id, false) }
          }
        })
      } catch (failure: Exception) {
        error = failure.message ?: "Could not delete the thread."
      }
    }
  }

  /** Wakes a snoozed thread, or puts it back to sleep. */
  fun setThreadSnoozed(thread: ThreadSummary, snoozed: Boolean) {
    viewModelScope.launch {
      try {
        sessionFor(thread)?.setThreadSnoozed(thread.id, snoozed)
        showNotice(if (snoozed) "The thread is asleep." else "The thread is awake.")
      } catch (failure: Exception) {
        error = failure.message ?: "Could not change the thread."
      }
    }
  }

  /** Marks a thread as not read, so the list points at it again. */
  fun markThreadUnread(thread: ThreadSummary) {
    viewModelScope.launch {
      try {
        sessionFor(thread)?.markThreadUnread(thread.id)
        showNotice("The thread was marked unread.")
      } catch (failure: Exception) {
        error = failure.message ?: "Could not mark the thread."
      }
    }
  }

  /** Takes back what the notice offered. */
  fun undoNotice() {
    val action = undoAction
    undoAction = null
    notice = null
    noticeJob?.cancel()
    action?.invoke()
  }

  /** Says what just happened, and offers to take it back. */
  private fun showNotice(message: String, undo: (() -> Unit)? = null) {
    undoAction = undo
    notice = message
    noticeJob?.cancel()
    noticeJob = viewModelScope.launch {
      delay(NOTICE_MS)
      notice = null
      undoAction = null
    }
  }

  /** Picks a photo to send with the next message. */
  fun attachPhoto(uri: android.net.Uri) {
    val context = getApplication<Application>()
    val photo = Photos.prepare(uri, context.contentResolver)
    if (photo == null) {
      error = "That photo could not be read."
      return
    }
    pendingPhoto = photo
  }

  /** Picks a file to send with the next message. */
  fun attachFile(uri: android.net.Uri) {
    val context = getApplication<Application>()
    val file = PeerFiles.prepare(uri, context.contentResolver)
    if (file == null) {
      error = "That file could not be read, or it is too big."
      return
    }
    pendingFile = file
  }

  /** Drops the photo the user picked. */
  fun clearPendingPhoto() {
    pendingPhoto = null
  }

  /** Drops the file the user picked. */
  fun clearPendingFile() {
    pendingFile = null
  }

  /**
   * The address a stored photo is served from. The link is short-lived, so it is minted
   * when the photo is about to be shown.
   */
  suspend fun attachmentUrl(attachment: StoredAttachment): String? {
    val thread = openThread ?: return null
    val session = sessionFor(thread) ?: return null
    return runCatching { session.attachmentUrl(attachment) }.getOrNull()
  }

  /** The server a project lives on. */
  private fun environmentForProject(projectId: String): String? =
    projectTitlesByEnvironment.entries.firstOrNull { it.value.containsKey(projectId) }?.key

  /** The connection to a server, by the environment it calls itself. */
  private fun sessionForEnvironment(environmentId: String?): PeerSession? =
    environmentId?.let { connections[it]?.session }

  private suspend fun openSession(endpoint: PeerEndpoint) {
    val token = Any()
    try {
      val opened =
        PeerSession.connect(
          endpoint = endpoint,
          callbackScope = viewModelScope,
          savedToken = store.tokenFor(endpoint.httpBaseUrl),
          onClosed = { reason -> onSessionClosed(reason, endpoint.httpBaseUrl, token) },
        )
      val environmentId = opened.environmentId.ifEmpty { endpoint.httpBaseUrl }
      val connection = ServerConnection(
        pairing = ServerPairing(endpoint.httpBaseUrl, opened.bearerToken),
        session = opened,
        environmentId = environmentId,
        token = token,
      )
      // The connection that was there before is let go of, and its socket is
      // closed quietly: its own close belongs to a connection that is gone.
      val previous = connections[environmentId]
      connections = connections + (environmentId to connection)
      previous?.session?.close()
      rememberPairing(ServerPairing(endpoint.httpBaseUrl, opened.bearerToken))
      codeInput = ""
      reconnectAttempts = 0
      error = null
      refreshEnvironmentLabel()
      screen = PeerScreen.THREADS
      publishActivity()
      opened.subscribeShell { item -> onShellItem(item, connection) }
    } catch (failure: Exception) {
      // The host may still be down, so keep trying.
      scheduleReconnect(failure.message ?: "Could not connect to the server.", endpoint)
    }
  }

  /** A dropped socket is not the end: the session outlives the connection. */
  private fun onSessionClosed(reason: String, serverInput: String, token: Any) {
    val connection = connections.values.firstOrNull { it.pairing.serverInput == serverInput } ?: return
    // A socket that closed after its connection was replaced is not the one
    // that is gone.
    if (connection.token !== token) return
    connections = connections - connection.environmentId
    refreshEnvironmentLabel()
    scheduleReconnect(reason, PeerEndpoints.parse(serverInput, "") ?: return)
  }

  private fun scheduleReconnect(reason: String, endpoint: PeerEndpoint) {
    val address = endpoint.httpBaseUrl
    if (address.isBlank() || store.tokenFor(address).isNullOrBlank()) {
      error = "$reason Pair again to reconnect."
      screen = PeerScreen.CONNECT
      return
    }
    // Each server waits for its own turn, so one server's wait never swallows
    // another's.
    if (reconnects[address]?.isActive == true) return
    val waitSeconds = minOf(60L, 1L shl minOf(reconnectAttempts, 5))
    reconnectAttempts += 1
    error = "$reason Reconnecting in ${waitSeconds}s."
    reconnects =
      reconnects +
        (address to
          viewModelScope.launch {
            delay(waitSeconds * 1_000)
            reconnects = reconnects - address
            openSession(endpoint)
          })
  }

  private fun onShellItem(item: JSONObject, connection: ServerConnection) {
    val environmentId = connection.environmentId
    val environmentLabel = connection.session.environmentLabel
    val titles = readProjectTitles(item.optJSONObject("snapshot") ?: JSONObject())
    when (item.optString("kind")) {
      "snapshot" -> {
        val snapshot = item.optJSONObject("snapshot") ?: return
        // A snapshot that names resolved repository roots only refreshes the
        // project metadata, and it names only the projects on those roots. The
        // thread list stays as it was, and the projects it leaves out keep the
        // names they already had.
        if (item.has("resolvedRepositoryIdentityRoots")) {
          if (titles.isNotEmpty()) {
            val known = projectTitlesByEnvironment[environmentId].orEmpty()
            projectTitlesByEnvironment = projectTitlesByEnvironment + (environmentId to known + titles)
            threads =
              threads.map { thread ->
                thread.copy(projectTitle = projectTitles[thread.projectId] ?: thread.projectTitle)
              }
          }
          return
        }
        projectTitlesByEnvironment = projectTitlesByEnvironment + (environmentId to titles)
        projectRootsByEnvironment =
          projectRootsByEnvironment + (environmentId to readProjectRoots(snapshot))
        val collected = mutableListOf<ThreadSummary>()
        readThreads(snapshot.optJSONArray("threads"), collected, environmentId, environmentLabel)
        val archived = mutableListOf<ThreadSummary>()
        readThreads(snapshot.optJSONArray("archivedThreads"), archived, environmentId, environmentLabel)
        // The server's own threads replace the ones it had before, and the other
        // servers' threads stay.
        knownThreads =
          knownThreads.filterKeys { !it.startsWith("$environmentId:") } +
            (collected + archived).associateBy { threadKey(it) }
        archivedByEnvironment =
          archivedByEnvironment + (environmentId to archived.map { threadKey(it) }.toSet())
        rebuildThreadList()
        publishActivity()
        wantedThreadId?.let { openThreadById(it) }
      }

      "thread.updated" -> {
        val shell = item.optJSONObject("thread") ?: return
        val summary =
          PeerParsing.thread(shell, projectTitles).copy(
            environmentId = environmentId,
            environmentLabel = environmentLabel,
          )
        val before = threads.associateBy { threadKey(it) }
        knownThreads = knownThreads + (threadKey(summary) to summary)
        rebuildThreadList()
        publishActivity()
        // A subagent belongs inside its parent, not in the list.
        if (!summary.isListed) return
        // The thread that changed, and the parents above it: a child that starts
        // waiting makes its parent wait too.
        for (id in affectedBy(summary)) {
          val after = threads.firstOrNull { threadKey(it) == id } ?: continue
          val alert = ThreadActivity.alertFor(before[id], after)
          if (alert != null) notify(alert)
        }
      }

      "thread.removed" -> {
        val id = item.optString("threadId")
        knownThreads = knownThreads - threadKey(environmentId, id)
        rebuildThreadList()
        publishActivity()
      }

      // A project that appears or changes its name after the phone connected
      // still has to be named, or the alerts name it by its id.
      "project.updated" -> {
        val project = item.optJSONObject("project") ?: return
        val id = project.optString("id")
        if (id.isEmpty()) return
        val title = project.optString("title").ifEmpty { id }
        val root = project.optString("workspaceRoot")
        val known = projectTitlesByEnvironment[environmentId].orEmpty()
        projectTitlesByEnvironment = projectTitlesByEnvironment + (environmentId to known + (id to title))
        if (root.isNotEmpty()) {
          val knownRoots = projectRootsByEnvironment[environmentId].orEmpty()
          projectRootsByEnvironment = projectRootsByEnvironment + (environmentId to knownRoots + (id to root))
        }
        threads =
          threads.map { thread ->
            if (thread.projectId == id) thread.copy(projectTitle = title) else thread
          }
        publishActivity()
      }

      "project.removed" -> {
        val id = item.optString("projectId")
        if (id.isEmpty()) return
        val known = projectTitlesByEnvironment[environmentId].orEmpty()
        projectTitlesByEnvironment = projectTitlesByEnvironment + (environmentId to known - id)
        val knownRoots = projectRootsByEnvironment[environmentId].orEmpty()
        projectRootsByEnvironment = projectRootsByEnvironment + (environmentId to knownRoots - id)
      }
    }
  }

  private fun onThreadItem(item: JSONObject) {
    when (item.optString("kind")) {
      "snapshot" -> {
        val projection = item.optJSONObject("projection") ?: return
        threadState.readSnapshot(projection)
        publishThreadState()
      }

      "event" -> {
        val event = item.optJSONObject("event") ?: return
        if (event.optString("type") == "thread.updated") {
          val title = event.optJSONObject("payload")?.optString("title").orEmpty()
          if (title.isNotEmpty()) {
            openThread = openThread?.copy(title = title)
          }
          return
        }
        if (!threadState.readEvent(event)) return
        publishThreadState()
      }
    }
  }

  /**
   * The chat, with the messages the phone sent but the server has not taken yet.
   * They stay apart from the turn items: a queued message turns into a turn item
   * under its own id, so keeping them together would show it twice.
   */
  /**
   * Publishes what the thread holds.
   *
   * The screen reads these while it draws, so they have to be state: a plain
   * getter would leave the old values on the screen when the server changes them.
   */
  private fun publishThreadState() {
    activeRun = threadState.activeRun
    isBusy = threadState.isBusy
    queuedRuns = threadState.queuedRuns
    queueIsHeld = threadState.queueIsHeld
    pendingQuestion = threadState.pendingQuestion
    pendingApproval = threadState.pendingApproval
    answeredRequestIds = threadState.answeredRequestIds
    sendMode = modeFor(alternate = false)
    val local =
      pendingSends
        .filter { !threadState.hasMessage(it.messageId) }
        .map { it.line }
    lines = threadState.lines + local
    subagents = threadState.visibleSubagents
    subagentsCollapsed = threadState.subagentsCollapsed
  }

  /** Takes one thread's alert away, for work the user has seen. */
  private fun clearAlert(threadId: String) {
    PeerNotifications.clearAlert(getApplication<Application>(), threadId)
  }

  /**
   * Says that the agent needs the user, or that its work ended.
   *
   * Nothing is said about the thread the user is looking at, because they can
   * see it. A thread that is open but out of sight still says it, because the
   * user is not there to look.
   */
  private fun notify(alert: ThreadAlert) {
    if (!notificationsEnabled) return
    if (alert.threadId == openThread?.id && inFrontOfUser()) return
    PeerNotifications.postAlerts(getApplication<Application>(), listOf(alert))
  }

  /** Whether the user has the app in front of them. */
  private fun inFrontOfUser(): Boolean =
    ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

  /**
   * Publishes what the agent is doing, so the card in the shade says it.
   *
   * The card itself is the service's foreground notification, so the service
   * reposts it. The app only says what the work is.
   */
  private fun publishActivity() {
    activityRows =
      threads.mapNotNull { thread ->
        val phase = ThreadActivity.phaseOf(thread)
        if (!ThreadActivity.isHappening(phase)) {
          null
        } else {
          ThreadActivityRow(
            threadId = thread.id,
            title = thread.title.ifEmpty { "Thread" },
            projectTitle = thread.projectTitle.ifEmpty { "T3 Code" },
            phase = phase,
          )
        }
      }
  }

  /** Keeps the app connected in the background, where the agent's work reaches it. */
  private fun startService() {
    val context = getApplication<Application>()
    runCatching { context.startForegroundService(Intent(context, PeerService::class.java)) }
  }

  /** Stops the background connection, for a user who disconnected. */
  private fun stopService() {
    val context = getApplication<Application>()
    runCatching { context.stopService(Intent(context, PeerService::class.java)) }
  }

  /**
   * Puts the list together again.
   *
   * A thread the user put away stays out, a subagent lives inside its parent,
   * and a thread that waits for the user waits because of what it asks itself
   * or because of what a child of it asks.
   */
  private fun rebuildThreadList() {
    threads = orderListedThreads(knownThreads.values, archivedThreadIds)
  }

  private fun threadKey(environmentId: String, threadId: String): String =
    "$environmentId:$threadId"

  /** The thread that changed, and the parents above it. */
  private fun affectedBy(thread: ThreadSummary): List<String> {
    val ids = mutableListOf(threadKey(thread))
    var parentId = thread.parentThreadId
    while (parentId.isNotEmpty() && !ids.contains(threadKey(thread.environmentId, parentId))) {
      ids += threadKey(thread.environmentId, parentId)
      parentId = knownThreads[threadKey(thread.environmentId, parentId)]?.parentThreadId.orEmpty()
    }
    return ids
  }

  private fun readProjectTitles(snapshot: JSONObject): Map<String, String> {
    val titles = mutableMapOf<String, String>()
    val projects = snapshot.optJSONArray("projects") ?: return titles
    for (index in 0 until projects.length()) {
      val project = projects.optJSONObject(index) ?: continue
      val id = project.optString("id")
      if (id.isNotEmpty()) titles[id] = project.optString("title").ifEmpty { id }
    }
    return titles
  }

  /** Where each project lives, so the app can ask the host about its branches. */
  private fun readProjectRoots(snapshot: JSONObject): Map<String, String> {
    val roots = mutableMapOf<String, String>()
    val projects = snapshot.optJSONArray("projects") ?: return roots
    for (index in 0 until projects.length()) {
      val project = projects.optJSONObject(index) ?: continue
      val id = project.optString("id")
      val root = project.optString("workspaceRoot")
      if (id.isNotEmpty() && root.isNotEmpty()) roots[id] = root
    }
    return roots
  }

  private fun readThreads(
    array: org.json.JSONArray?,
    into: MutableList<ThreadSummary>,
    environmentId: String,
    environmentLabel: String,
  ) {
    if (array == null) return
    for (index in 0 until array.length()) {
      val shell = array.optJSONObject(index) ?: continue
      into +=
        PeerParsing.thread(shell, projectTitles).copy(
          environmentId = environmentId,
          environmentLabel = environmentLabel,
        )
    }
  }

  override fun onCleared() {
    super.onCleared()
    searchJob?.cancel()
    noticeJob?.cancel()
    // The app is gone, so the sockets have nothing to talk to.
    for (connection in connections.values) connection.session.close()
    connections = emptyMap()
  }
}
