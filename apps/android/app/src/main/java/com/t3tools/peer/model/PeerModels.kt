package com.t3tools.peer.model

import org.json.JSONObject

data class ThreadSummary(
  val id: String,
  val title: String,
  val projectId: String,
  val projectTitle: String,
  val branch: String,
  val status: String,
  val updatedAt: String,
  /** Subagents and side chats live inside their parent, never in the list. */
  val isListed: Boolean = true,
  val parentThreadId: String = "",
  /** Where the thread runs, when it has a worktree of its own. */
  val worktreePath: String = "",
  /** When the last run of this thread finished, so a finished run can be pointed out. */
  val latestRunCompletedAt: String = "",
  /** When the thread's run settled. A settled thread is finished, an idle one is not. */
  val settledAt: String = "",
  /** Whether the server set the thread aside, so it stays out of the way. */
  val settled: Boolean = false,
  /** Whether the agent is waiting for the user to answer something. */
  val needsAttention: Boolean = false,
  /** What the agent is waiting for, when it is waiting. */
  val pendingRequestKind: String = "",
  /** The model the thread runs on, which a new thread of the same project takes. */
  val modelSelection: JSONObject? = null,
  /** The mode the thread runs in, which a new thread of the same project takes. */
  val runtimeMode: String = "",
  /** How the agent talks to the user, which a new thread of the same project takes. */
  val interactionMode: String = "",
  /** The status of the activity run, when the thread has one running. */
  val activityRunStatus: String = "",
  /** Whether work the agent left running holds the thread's completion. */
  val parkedAtIdle: Boolean = false,
  /** How the thread stands to its parent: a subagent, a fork, or nothing. */
  val relationshipToParent: String = "",
  /** Whether the thread is a side chat of another thread. */
  val sideChat: Boolean = false,
  /** Where the thread came from: the user, the provider, or another agent. */
  val creationSource: String = "",
  /** The server the thread lives on, when the app follows more than one. */
  val environmentId: String = "",
  /** What the server calls itself, when the app follows more than one. */
  val environmentLabel: String = "",
) {
  /**
   * The status the thread's run is in, the way the desktop app reads it.
   *
   * An activity run is the run that is really going on, so it outranks the
   * thread's own status. Work the agent left running holds the thread like a
   * wait, and a held thread is idle.
   */
  val runStatus: String
    get() = if (parkedAtIdle) "idle" else activityRunStatus.ifEmpty { status }

  /** Whether the thread's run is still going. */
  val runIsLive: Boolean
    get() = runStatus in LIVE_RUN_STATUSES

  companion object {
    private val LIVE_RUN_STATUSES = setOf("preparing", "starting", "running", "waiting")
  }
}

/** A project the server knows, by name. */
data class ProjectChoice(val id: String, val title: String, val root: String = "")

/**
 * A thread's own name, with the server it lives on.
 *
 * The phone can follow more than one server, and two of them can hold a thread
 * with the same id, so the server is part of the name.
 */
fun threadKey(thread: ThreadSummary): String = "${thread.environmentId}:${thread.id}"

/**
 * The projects the list can be narrowed to.
 *
 * The list comes from the server rather than from the threads on screen, so a
 * project keeps its place in the filter even when every one of its threads is
 * put away or belongs to a subagent. A thread whose project the server did not
 * name is added, so no thread is left without a way to be found.
 */
fun projectChoices(
  projectTitles: Map<String, String>,
  projectRoots: Map<String, String>,
  threads: List<ThreadSummary>,
): List<ProjectChoice> =
  (projectTitles.map { (id, title) -> ProjectChoice(id, title, projectRoots[id].orEmpty()) } +
    threads.map { ProjectChoice(it.projectId, it.projectTitle) })
    .distinctBy { it.id }
    .sortedBy { it.title.lowercase() }

/**
 * The part of a project's path that tells it from the others with the same name.
 *
 * Two checkouts can share a folder name, and a chip that says only the name
 * leaves the reader guessing which one the list is narrowed to. The shortest
 * tail of the path that differs says it, and a project on its own needs none.
 */
fun distinguishingPaths(projects: List<ProjectChoice>): Map<String, String> {
  val paths = mutableMapOf<String, String>()
  for (group in projects.groupBy { it.title }.values) {
    if (group.size < 2) continue
    for (project in group) {
      val segments = project.root.split('/').filter { it.isNotEmpty() }
      if (segments.isEmpty()) continue
      // The folder's own name is the title the reader already sees, so the
      // path that tells them apart is the one above it.
      val parents = segments.dropLast(1)
      val others =
        group
          .filter { it.id != project.id }
          .map { other -> other.root.split('/').filter { it.isNotEmpty() }.dropLast(1) }
      var take = 2
      while (take > 0) {
        val tail = parents.takeLast(take).joinToString("/")
        val clashes = others.any { it.takeLast(take).joinToString("/") == tail }
        if (!clashes) {
          paths[project.id] = tail
          break
        }
        take--
      }
    }
  }
  return paths
}

enum class ChatRole { USER, ASSISTANT, SYSTEM }

data class ChatLine(
  val id: String,
  val role: ChatRole,
  val text: String,
  val streaming: Boolean,
  /** The server has the message, but no run has started it yet. */
  val pending: Boolean = false,
  /** The phone has the message, but the server has not taken it yet. */
  val sending: Boolean = false,
  /** The message the line carries, when the server knows it. */
  val messageId: String = "",
  /** The question the agent asked, when this line is one. */
  val question: AgentQuestion? = null,
  /** The permission the agent asked for, when this line is one. */
  val approval: AgentApproval? = null,
  /** The photos the message carries. */
  val attachments: List<StoredAttachment> = emptyList(),
)

/** An option the agent offered with its question. */
data class AgentQuestionOption(
  val label: String,
  val description: String = "",
  val value: String = "",
)

/** A question the agent asked, and the request that carries the answer. */
data class AgentQuestion(
  /** The request the answer goes back on. */
  val requestId: String,
  val id: String,
  val header: String = "",
  val question: String,
  val options: List<AgentQuestionOption> = emptyList(),
  val allowCustomAnswer: Boolean = true,
  val required: Boolean = false,
)

/** A run the server took but has not started. */
data class QueuedRun(
  val id: String,
  val userMessageId: String,
  val status: String,
  val ordinal: Int,
  val queuePosition: Int?,
  /** Whether the queue is held, so nothing starts it on its own. */
  val held: Boolean = false,
)

/** A message the user sent that the server keeps for a later run. */
data class PendingMessage(
  val id: String,
  val text: String,
  val createdAt: String,
  /** The photos the message carries. */
  val attachments: List<StoredAttachment> = emptyList(),
)

/** Another agent working inside this thread. */
data class SubagentSummary(
  val id: String,
  val parentNodeId: String,
  val childThreadId: String,
  val title: String,
  val status: String,
  val progress: String,
  val result: String,
  val startedAt: String,
  val completedAt: String,
  /** The environment a delegated task runs in, when it runs in another one. */
  val remoteEnvironmentId: String = "",
)

/** A branch or tag the host knows about in a checkout. */
data class BranchRef(
  val name: String,
  val isRemote: Boolean,
  val current: Boolean,
  val worktreePath: String,
)

object PeerParsing {
  /** A refresh of the provider's own credentials is not the user's business. */
  private const val AUTH_REFRESH = "auth_refresh"

  fun thread(shell: JSONObject, projectTitles: Map<String, String>): ThreadSummary {
    val projectId = shell.optString("projectId")
    val lineage = shell.optJSONObject("lineage")
    val relationshipToParent = lineage?.text("relationshipToParent").orEmpty()
    val sideChat = lineage?.optBoolean("sideChat") ?: false
    val pendingRequest = shell.optJSONObject("pendingRuntimeRequest")
    val status = shell.optString("status")
    return ThreadSummary(
      id = shell.optString("id"),
      title = shell.optString("title").ifEmpty { "Untitled" },
      projectId = projectId,
      projectTitle = projectTitles[projectId] ?: projectId,
      branch = shell.text("branch"),
      status = status,
      updatedAt = shell.optString("updatedAt"),
      isListed = relationshipToParent != "subagent" && !sideChat,
      parentThreadId = lineage?.text("parentThreadId").orEmpty(),
      worktreePath = shell.text("worktreePath"),
      latestRunCompletedAt = shell.text("latestRunCompletedAt"),
      settledAt = shell.text("settledAt"),
      settled = shell.text("settledOverride") == "settled" && shell.text("settledAt").isNotEmpty(),
      needsAttention = pendingRequest != null && pendingRequest.optString("kind") != AUTH_REFRESH,
      pendingRequestKind = pendingRequest?.optString("kind").orEmpty(),
      modelSelection = shell.optJSONObject("modelSelection"),
      runtimeMode = shell.optString("runtimeMode"),
      interactionMode = shell.optString("interactionMode"),
      activityRunStatus = shell.text("activityRunStatus"),
      parkedAtIdle = shell.holdsCompletion() && status != "failed",
      relationshipToParent = relationshipToParent,
      sideChat = sideChat,
      creationSource = shell.optString("creationSource"),
    )
  }

  /**
   * Whether work the agent left running holds the thread's completion.
   *
   * A command or a monitor is as often a dev server as a wait, so it holds only
   * when the agent marked it awaited. A subagent or a background task holds on
   * its own.
   */
  private fun JSONObject.holdsCompletion(): Boolean {
    val tasks = optJSONArray("pendingBackgroundTasks") ?: return false
    for (index in 0 until tasks.length()) {
      val task = tasks.optJSONObject(index) ?: continue
      if (task.optBoolean("awaited")) return true
      val kind = task.optString("kind")
      if (kind == "subagent" || kind == "background_task") return true
    }
    return false
  }

  /** Reads the messages of a thread out of a thread projection. */
  fun lines(projection: JSONObject): List<ChatLine> {
    val items = projection.optJSONArray("visibleTurnItems")
      ?: projection.optJSONArray("turnItems")
      ?: return emptyList()
    val lines = mutableListOf<ChatLine>()
    for (index in 0 until items.length()) {
      val entry = items.optJSONObject(index) ?: continue
      val item = entry.optJSONObject("item") ?: entry
      val line = line(item) ?: continue
      lines += line
    }
    return lines
  }

  /** Turns one turn item into something worth showing in a chat. */
  fun line(item: JSONObject): ChatLine? {
    val id = item.optString("id")
    if (id.isEmpty()) return null
    val type = item.optString("type")
    val streaming = item.optBoolean("streaming")
    return when (type) {
      "user_message" ->
        ChatLine(
          id,
          ChatRole.USER,
          item.optString("text"),
          streaming,
          messageId = item.optString("messageId"),
          attachments = attachments(item),
        )

      "assistant_message" ->
        ChatLine(id, ChatRole.ASSISTANT, item.optString("text"), streaming)

      "reasoning" ->
        ChatLine(id, ChatRole.SYSTEM, item.optString("text"), streaming)

      "notification" ->
        ChatLine(id, ChatRole.SYSTEM, item.optString("text"), streaming)

      "proposed_plan" ->
        ChatLine(id, ChatRole.ASSISTANT, item.optString("markdown"), streaming)

      "user_input_request" ->
        ChatLine(
          id,
          ChatRole.SYSTEM,
          "The agent asked a question.",
          false,
          question = question(item),
        )

      "approval_request" ->
        ChatLine(
          id,
          ChatRole.SYSTEM,
          "The agent asked for approval.",
          false,
          approval = PeerApprovals.from(item),
        )

      "command_execution" ->
        ChatLine(id, ChatRole.SYSTEM, "Ran a command.", false)

      "file_change" ->
        ChatLine(id, ChatRole.SYSTEM, "Changed ${item.optString("fileName")}", false)

      "todo_list" ->
        ChatLine(id, ChatRole.SYSTEM, "Updated the plan.", false)

      "checkpoint" ->
        ChatLine(id, ChatRole.SYSTEM, "Saved a checkpoint.", false)

      "web_search" ->
        ChatLine(id, ChatRole.SYSTEM, "Searched the web.", false)

      "file_search" ->
        ChatLine(id, ChatRole.SYSTEM, "Searched files.", false)

      else -> null
    }
  }

  /** The photos a message carries. */
  fun attachments(item: JSONObject): List<StoredAttachment> {
    val array = item.optJSONArray("attachments") ?: return emptyList()
    val parsed = mutableListOf<StoredAttachment>()
    for (index in 0 until array.length()) {
      val attachment = array.optJSONObject(index) ?: continue
      val id = attachment.optString("id")
      if (id.isEmpty()) continue
      parsed +=
        StoredAttachment(
          id = id,
          name = attachment.optString("name"),
          mimeType = attachment.optString("mimeType"),
          sizeBytes = attachment.optInt("sizeBytes"),
        )
    }
    return parsed
  }

  /** The question the agent asked, when the item carries one. */
  fun question(item: JSONObject): AgentQuestion? {
    val requestId = item.optString("requestId")
    if (requestId.isEmpty()) return null
    val questions = item.optJSONArray("questions") ?: return null
    val first = questions.optJSONObject(0) ?: return null
    val text = first.optString("question")
    if (text.isEmpty()) return null
    val options = mutableListOf<AgentQuestionOption>()
    val raw = first.optJSONArray("options")
    if (raw != null) {
      for (index in 0 until raw.length()) {
        val option = raw.optJSONObject(index) ?: continue
        val label = option.optString("label")
        if (label.isEmpty()) continue
        options +=
          AgentQuestionOption(
            label = label,
            description = option.optString("description"),
            value = option.optString("value").ifEmpty { label },
          )
      }
    }
    return AgentQuestion(
      requestId = requestId,
      id = first.optString("id"),
      header = first.optString("header"),
      question = text,
      options = options,
      allowCustomAnswer = first.optBoolean("allowCustomAnswer", true),
      required = first.optBoolean("required", false),
    )
  }

  /** The runs of a thread projection, newest last. */
  fun runs(projection: JSONObject): List<QueuedRun> {
    val runs = projection.optJSONArray("runs") ?: return emptyList()
    val parsed = mutableListOf<QueuedRun>()
    for (index in 0 until runs.length()) {
      val run = runs.optJSONObject(index) ?: continue
      parsed += run(run) ?: continue
    }
    return parsed
  }

  fun run(run: JSONObject): QueuedRun? {
    val id = run.optString("id")
    if (id.isEmpty()) return null
    return QueuedRun(
      id = id,
      userMessageId = run.optString("userMessageId"),
      status = run.optString("status"),
      ordinal = run.optInt("ordinal", 0),
      queuePosition = if (run.isNull("queuePosition")) null else run.optInt("queuePosition"),
      held = run.optBoolean("queueHeld", false),
    )
  }

  /** The user messages of a thread projection that no run has taken yet. */
  fun messages(projection: JSONObject): List<PendingMessage> {
    val messages = projection.optJSONArray("messages") ?: return emptyList()
    val parsed = mutableListOf<PendingMessage>()
    for (index in 0 until messages.length()) {
      val message = messages.optJSONObject(index) ?: continue
      parsed += message(message) ?: continue
    }
    return parsed
  }

  fun message(message: JSONObject): PendingMessage? {
    val id = message.optString("id")
    if (id.isEmpty()) return null
    if (message.optString("role") != "user") return null
    // The server's own messages are not the user's, so they are never pending.
    if (message.has("notification") || message.has("delegatedCompletion")) return null
    val text = guestText(message) ?: message.optString("text")
    if (text.isEmpty()) return null
    return PendingMessage(
      id = id,
      text = text,
      createdAt = message.optString("createdAt"),
      attachments = attachments(message),
    )
  }

  /** The words a guest wrote, when the message came in through a shared link. */
  private fun guestText(message: JSONObject): String? {
    val guest = message.optJSONObject("context")?.optJSONObject("guest") ?: return null
    return guest.optString("text").ifEmpty { null }
  }

  /**
   * The messages no run has started yet, in the order the queue holds them.
   *
   * They stay apart from the turn items: a queued message turns into a turn
   * item under its own id, so keeping them together would show it twice.
   */
  fun pendingLines(runs: List<QueuedRun>, messages: List<PendingMessage>): List<ChatLine> {
    val byId = messages.associateBy { it.id }
    return runs
      .filter { it.status == "queued" }
      .sortedWith(compareBy({ it.queuePosition ?: it.ordinal }, { it.ordinal }))
      .mapNotNull { run ->
        val message = byId[run.userMessageId] ?: return@mapNotNull null
        ChatLine(
          id = "pending:${run.id}",
          role = ChatRole.USER,
          text = message.text,
          streaming = false,
          pending = true,
          attachments = message.attachments,
        )
      }
  }

  /** The other agents working inside a thread. */
  fun subagents(projection: JSONObject): List<SubagentSummary> {    val subagents = projection.optJSONArray("subagents") ?: return emptyList()
    val parsed = mutableListOf<SubagentSummary>()
    for (index in 0 until subagents.length()) {
      val subagent = subagents.optJSONObject(index) ?: continue
      parsed += subagent(subagent) ?: continue
    }
    return parsed
  }

  fun subagent(subagent: JSONObject): SubagentSummary? {
    val id = subagent.text("id")
    if (id.isEmpty()) return null
    // A task that runs in another environment has no child thread here; it
    // names the thread it runs as over there.
    val remote = subagent.optJSONObject("remoteChild")
    val title =
      subagent
        .text("title")
        .ifEmpty { remote?.text("title").orEmpty() }
        .ifEmpty { subagent.text("prompt").take(60) }
    return SubagentSummary(
      id = id,
      parentNodeId = subagent.text("parentNodeId"),
      childThreadId = subagent.text("childThreadId").ifEmpty { remote?.text("threadId").orEmpty() },
      title = title,
      status = subagent.text("status"),
      progress = subagent.text("progress"),
      result = subagent.text("result"),
      startedAt = subagent.text("startedAt"),
      completedAt = subagent.text("completedAt"),
      remoteEnvironmentId = remote?.text("environmentId").orEmpty(),
    )
  }

  /** A text field the server may leave empty: a JSON null means the same as absent. */
  private fun JSONObject.text(name: String): String =
    if (isNull(name)) "" else optString(name)
}
