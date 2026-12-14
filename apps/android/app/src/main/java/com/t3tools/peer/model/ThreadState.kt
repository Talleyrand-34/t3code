package com.t3tools.peer.model

/**
 * Where a thread stands, as the desktop app groups them.
 *
 * The order the groups appear in is the order the reader wants them: the work
 * that is happening now, then the threads that wait for an answer, then the ones
 * that are done, and last the ones that were set aside.
 */
enum class ThreadState {
  /** A run is in the thread, so the agent is working on it. */
  WORKING,

  /** The agent asked the user something and cannot go on until they answer. */
  ATTENTION,

  /** The run finished and the thread was left open. */
  FINISHED,

  /** Nothing is running and nothing was left open: the thread sits idle. */
  IDLE,

  /** The thread was set aside; it is out of the way until it is looked at. */
  SETTLED;

  companion object {
    /** The groups, in the order the reader wants them. */
    val ORDER: List<ThreadState> = listOf(WORKING, ATTENTION, FINISHED, IDLE, SETTLED)

    /**
     * The group a thread belongs to first.
     *
     * A thread that is working and waits for the user is listed under both, and
     * the working one comes first.
     */
    fun of(thread: ThreadSummary): ThreadState = groupsOf(thread).first()

    internal val WORKING_STATUSES =
      setOf("running", "starting", "preparing", "queued", "waiting")
    internal val BROKEN_STATUSES = setOf("failed", "interrupted", "cancelled")
  }
}

/**
 * The groups a thread is listed under.
 *
 * A thread that is working and waits for the user is in both groups: the agent
 * is busy with it, and it cannot go on until the user answers. A thread the
 * server set aside is settled, whatever its run did. A run that failed or was
 * cancelled is idle, not finished, because nothing was delivered. A thread whose
 * run settled is finished, and the rest are idle.
 */
fun groupsOf(thread: ThreadSummary): List<ThreadState> {
  if (thread.settled) return listOf(ThreadState.SETTLED)
  val groups = mutableListOf<ThreadState>()
  if (thread.runStatus in ThreadState.WORKING_STATUSES) groups += ThreadState.WORKING
  if (thread.needsAttention) groups += ThreadState.ATTENTION
  if (groups.isNotEmpty()) return groups
  if (thread.runStatus in ThreadState.BROKEN_STATUSES) return listOf(ThreadState.IDLE)
  if (thread.settledAt.isNotEmpty() || thread.latestRunCompletedAt.isNotEmpty()) {
    return listOf(ThreadState.FINISHED)
  }
  return listOf(ThreadState.IDLE)
}

/**
 * The threads in the order the reader wants them: the ones that are working,
 * then the ones waiting for an answer, then the ones that finished, then the
 * idle ones, and last the ones that were set aside. Inside a group the newest
 * comes first, because the server hands the list over oldest first.
 *
 * Every thread is in one group here. A thread that works and waits for the
 * user has a row in each group, which the list of rows builds.
 */
fun orderThreads(threads: List<ThreadSummary>): List<ThreadSummary> =
  ThreadState.ORDER.flatMap { state ->
    threads.filter { ThreadState.of(it) == state }.sortedWith(ThreadOrdering.newestFirst)
  }

/**
 * The threads the list shows, gathered from every server the phone follows.
 *
 * A thread the user put away stays out, a subagent lives inside its parent, and
 * a thread that waits for the user waits because of what it asks itself or
 * because of what a child of it asks.
 */
fun orderListedThreads(
  threads: Collection<ThreadSummary>,
  archived: Set<String>,
): List<ThreadSummary> {
  val awaiting = ThreadAttention.awaitingUser(threads)
  return orderThreads(
    threads
      .filter { it.isListed && threadKey(it) !in archived }
      .map { it.copy(needsAttention = it.needsAttention || threadKey(it) in awaiting) },
  )
}
