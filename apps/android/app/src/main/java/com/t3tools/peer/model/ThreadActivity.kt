package com.t3tools.peer.model

import java.time.Duration
import java.time.Instant

/**
 * What the agent is doing in a thread, in the words the app shows.
 *
 * The words are the ones the official app uses, so a notification from this
 * client reads the same as one from the full app.
 */
enum class ThreadPhase(val status: String) {
  /** The agent waits for the user to allow something. */
  NEEDS_APPROVAL("Approval"),

  /** The agent asked the user a question. */
  NEEDS_INPUT("Input"),

  /** The agent is starting up. */
  CONNECTING("Connecting"),

  /** The agent is working. */
  WORKING("Working"),

  /** The agent finished its work. */
  DONE("Done"),

  /** The agent's work failed. */
  FAILED("Failed"),

  /** Nothing is happening in the thread. */
  IDLE("Waiting"),
}

/** Something the user must hear about. */
data class ThreadAlert(
  /** Which thread it is about. */
  val threadId: String,
  /** The thread's title, which is the title of the notification. */
  val threadTitle: String,
  /** The project the thread belongs to, which the notification names after the status. */
  val projectTitle: String,
  /** What happened. */
  val phase: ThreadPhase,
)

/** One thread on the card that says what the agent is doing. */
data class ThreadActivityRow(
  /** Which thread it is. */
  val threadId: String,
  /** The thread's title. */
  val title: String,
  /** The project the thread belongs to. */
  val projectTitle: String,
  /** What the agent is doing there. */
  val phase: ThreadPhase,
)

/**
 * The summary of a group of alerts.
 *
 * It names the threads, so the shade says how many there are without the reader
 * opening each one.
 */
data class AlertSummary(
  /** The group the alerts share. */
  val group: String,
  /** The title of the summary. */
  val title: String,
  /** One line per thread, naming it. */
  val lines: List<String>,
) {
  companion object {
    /** The group the alerts that wait for the user share. */
    const val NEEDS_YOU = "needs-you"

    /** The group the alerts that report finished work share. */
    const val FINISHED = "finished"

    /** How many threads the summary of a group names. */
    const val MAX_LINES = 5

    /** The group an alert belongs to. */
    fun groupOf(alert: ThreadAlert): String =
      when (alert.phase) {
        ThreadPhase.NEEDS_APPROVAL, ThreadPhase.NEEDS_INPUT -> NEEDS_YOU
        else -> FINISHED
      }

    /**
     * The summary of a group of alerts, or nothing when the group holds one.
     *
     * A single notification says everything on its own, so a group of one has
     * no summary: it would only get in the way.
     */
    fun of(alerts: List<ThreadAlert>): AlertSummary? {
      if (alerts.size <= 1) return null
      val group = groupOf(alerts.first())
      return AlertSummary(
        group = group,
        title =
          if (group == NEEDS_YOU) {
            "${alerts.size} threads need you"
          } else {
            "${alerts.size} threads finished"
          },
        lines = alerts.take(MAX_LINES).map { "${it.threadTitle} · ${it.projectTitle}" },
      )
    }
  }
}

/**
 * Reads a thread's activity out of what the server said about it.
 *
 * The shell carries the run's status and the request the agent is waiting on,
 * so the phase follows from those two. A run that has just ended is recognised
 * by the moment it completed, which is the only sign the shell keeps of it.
 */
object ThreadActivity {
  /** The phase a thread is in. */
  fun phaseOf(thread: ThreadSummary): ThreadPhase =
    when {
      thread.pendingRequestKind == USER_INPUT -> ThreadPhase.NEEDS_INPUT
      // A refresh of the provider's own credentials is not the user's business,
      // so it never asks for anything.
      thread.pendingRequestKind == AUTH_REFRESH -> statusPhase(thread)
      // The agent waits for the user. The kind says how, and when the server
      // does not name one, it is a permission.
      thread.needsAttention -> ThreadPhase.NEEDS_APPROVAL
      else -> statusPhase(thread)
    }

  /** The phase a thread's run leaves it in. */
  private fun statusPhase(thread: ThreadSummary): ThreadPhase =
    when (thread.runStatus) {
      "failed" -> ThreadPhase.FAILED
      "completed" -> ThreadPhase.DONE
      "starting", "preparing" -> ThreadPhase.CONNECTING
      "running", "waiting", "queued" -> ThreadPhase.WORKING
      else -> ThreadPhase.IDLE
    }

  /**
   * Whether the agent is doing something in the thread right now.
   *
   * A run that has already ended is not something the card says, because the
   * card says what is happening, not what happened.
   */
  fun isHappening(phase: ThreadPhase): Boolean =
    when (phase) {
      ThreadPhase.CONNECTING,
      ThreadPhase.WORKING,
      ThreadPhase.NEEDS_APPROVAL,
      ThreadPhase.NEEDS_INPUT -> true
      else -> false
    }

  /**
   * The alert a thread's change calls for, or nothing when the user need not hear.
   *
   * A thread that starts waiting for the user is worth an alert, and so is one
   * whose run has just ended. A thread that was already waiting does not ask
   * twice, and a thread the app has not seen before has nothing to compare
   * with, so it asks nothing either.
   *
   * Work that ended long ago is not news: the app says it when it happens, not
   * when it comes back to a phone that was away.
   */
  fun alertFor(
    before: ThreadSummary?,
    after: ThreadSummary,
    now: Instant = Instant.now(),
  ): ThreadAlert? {
    if (before == null) return null
    if (before.id != after.id) return null

    val phase = phaseOf(after)
    val wasWaiting = phaseOf(before).waitsForTheUser()
    if (!wasWaiting && phase.waitsForTheUser()) return alert(after, phase)

    val ended = after.latestRunCompletedAt
    if (before.latestRunCompletedAt == ended || ended.isEmpty() || !justEnded(ended, now)) {
      return null
    }
    return alert(after, if (after.runStatus == "failed") ThreadPhase.FAILED else ThreadPhase.DONE)
  }

  /** Whether the run of a thread ended just now. */
  private fun justEnded(completedAt: String, now: Instant): Boolean =
    runCatching { Instant.parse(completedAt) }
      .getOrNull()
      ?.let { ended ->
        val since = Duration.between(ended, now)
        !since.isNegative && since.toMinutes() < FRESH_MINUTES
      } ?: false

  /** Whether a phase waits for the user to do something. */
  private fun ThreadPhase.waitsForTheUser(): Boolean =
    this == ThreadPhase.NEEDS_APPROVAL || this == ThreadPhase.NEEDS_INPUT

  private fun alert(thread: ThreadSummary, phase: ThreadPhase): ThreadAlert =
    ThreadAlert(
      threadId = thread.id,
      threadTitle = thread.title.ifEmpty { "Thread" },
      projectTitle = thread.projectTitle.ifEmpty { "T3 Code" },
      phase = phase,
    )

  /** The kind of request that asks the user a question rather than for permission. */
  private const val USER_INPUT = "user_input"

  /** The kind of request that refreshes the provider's own credentials. */
  private const val AUTH_REFRESH = "auth_refresh"

  /** How long after a run ended the app still says so. */
  private const val FRESH_MINUTES = 2L
}
