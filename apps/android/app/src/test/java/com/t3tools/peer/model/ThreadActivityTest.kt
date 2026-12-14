package com.t3tools.peer.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadActivityTest {
  @Test
  fun `a thread waiting for a permission says so`() {
    assertEquals(ThreadPhase.NEEDS_APPROVAL, ThreadActivity.phaseOf(thread(needsAttention = true)))
  }

  @Test
  fun `a thread waiting for an answer says so`() {
    assertEquals(
      ThreadPhase.NEEDS_INPUT,
      ThreadActivity.phaseOf(thread(needsAttention = true, pendingRequestKind = "user_input")),
    )
  }

  @Test
  fun `a working thread says it is working`() {
    assertEquals(ThreadPhase.WORKING, ThreadActivity.phaseOf(thread(status = "running")))
  }

  @Test
  fun `a thread that is starting says it is connecting`() {
    assertEquals(ThreadPhase.CONNECTING, ThreadActivity.phaseOf(thread(status = "starting")))
  }

  @Test
  fun `a thread that failed says it failed`() {
    assertEquals(ThreadPhase.FAILED, ThreadActivity.phaseOf(thread(status = "failed")))
  }

  @Test
  fun `a thread with nothing running waits`() {
    assertEquals(ThreadPhase.IDLE, ThreadActivity.phaseOf(thread(status = "idle")))
  }

  @Test
  fun `only work that is happening now is on the card`() {
    assertTrue(ThreadActivity.isHappening(ThreadPhase.WORKING))
    assertTrue(ThreadActivity.isHappening(ThreadPhase.NEEDS_APPROVAL))
    assertTrue(ThreadActivity.isHappening(ThreadPhase.NEEDS_INPUT))
    assertTrue(ThreadActivity.isHappening(ThreadPhase.CONNECTING))
    assertFalse(ThreadActivity.isHappening(ThreadPhase.DONE))
    assertFalse(ThreadActivity.isHappening(ThreadPhase.FAILED))
    assertFalse(ThreadActivity.isHappening(ThreadPhase.IDLE))
  }

  @Test
  fun `a thread that starts waiting asks the user`() {
    val alert =
      ThreadActivity.alertFor(
        before = thread(status = "running"),
        after = thread(status = "waiting", needsAttention = true),
      )

    assertEquals(ThreadPhase.NEEDS_APPROVAL, alert?.phase)
    assertEquals("A thread", alert?.threadTitle)
    assertEquals("A project", alert?.projectTitle)
  }

  @Test
  fun `a thread that was already waiting does not ask again`() {
    val alert =
      ThreadActivity.alertFor(
        before = thread(status = "waiting", needsAttention = true),
        after = thread(status = "waiting", needsAttention = true),
      )

    assertNull(alert)
  }

  @Test
  fun `a thread the app has not seen before asks nothing`() {
    assertNull(ThreadActivity.alertFor(before = null, after = thread(needsAttention = true)))
  }

  @Test
  fun `a refresh of the provider's own credentials asks nothing`() {
    val alert =
      ThreadActivity.alertFor(
        before = thread(status = "running"),
        after = thread(status = "running", needsAttention = true, pendingRequestKind = "auth_refresh"),
      )

    assertNull(alert)
  }

  @Test
  fun `a thread whose run just finished says it is done`() {
    val alert =
      ThreadActivity.alertFor(
        before = thread(status = "running"),
        after = thread(status = "completed", latestRunCompletedAt = "2026-11-11T09:59:00Z"),
        now = Instant.parse("2026-11-11T10:00:00Z"),
      )

    assertEquals(ThreadPhase.DONE, alert?.phase)
  }

  @Test
  fun `a thread whose run failed says it failed`() {
    val alert =
      ThreadActivity.alertFor(
        before = thread(status = "running"),
        after = thread(status = "failed", latestRunCompletedAt = "2026-11-11T09:59:00Z"),
        now = Instant.parse("2026-11-11T10:00:00Z"),
      )

    assertEquals(ThreadPhase.FAILED, alert?.phase)
  }

  @Test
  fun `work that ended long ago is not news`() {
    val alert =
      ThreadActivity.alertFor(
        before = thread(status = "running"),
        after = thread(status = "completed", latestRunCompletedAt = "2026-11-11T08:00:00Z"),
        now = Instant.parse("2026-11-11T10:00:00Z"),
      )

    assertNull(alert)
  }

  @Test
  fun `a thread that was already finished does not say it again`() {
    val alert =
      ThreadActivity.alertFor(
        before = thread(status = "completed", latestRunCompletedAt = "2026-11-11T10:00:00.000Z"),
        after = thread(status = "completed", latestRunCompletedAt = "2026-11-11T10:00:00.000Z"),
      )

    assertNull(alert)
  }

  @Test
  fun `one alert needs no summary`() {
    assertNull(AlertSummary.of(listOf(alert(ThreadPhase.NEEDS_APPROVAL))))
  }

  @Test
  fun `a summary counts the threads that wait`() {
    val summary =
      AlertSummary.of(
        listOf(
          alert(ThreadPhase.NEEDS_APPROVAL, title = "First"),
          alert(ThreadPhase.NEEDS_INPUT, title = "Second"),
        ),
      )

    assertEquals(AlertSummary.NEEDS_YOU, summary?.group)
    assertEquals("2 threads need you", summary?.title)
    assertEquals(listOf("First · A project", "Second · A project"), summary?.lines)
  }

  @Test
  fun `a summary counts the threads that finished`() {
    val summary =
      AlertSummary.of(
        listOf(
          alert(ThreadPhase.DONE, title = "First"),
          alert(ThreadPhase.FAILED, title = "Second"),
        ),
      )

    assertEquals(AlertSummary.FINISHED, summary?.group)
    assertEquals("2 threads finished", summary?.title)
  }

  @Test
  fun `a summary names five threads at most`() {
    val summary = AlertSummary.of((1..7).map { alert(ThreadPhase.NEEDS_APPROVAL, title = "Thread $it") })

    assertEquals("7 threads need you", summary?.title)
    assertEquals(AlertSummary.MAX_LINES, summary?.lines?.size)
  }

  private fun alert(phase: ThreadPhase, title: String = "A thread"): ThreadAlert =
    ThreadAlert(
      threadId = "thread-1",
      threadTitle = title,
      projectTitle = "A project",
      phase = phase,
    )

  private fun thread(
    id: String = "thread-1",
    title: String = "A thread",
    projectTitle: String = "A project",
    status: String = "idle",
    needsAttention: Boolean = false,
    pendingRequestKind: String = "",
    latestRunCompletedAt: String = "",
    updatedAt: String = "2026-11-11T09:00:00.000Z",
  ): ThreadSummary =
    ThreadSummary(
      id = id,
      title = title,
      projectId = "project-1",
      projectTitle = projectTitle,
      branch = "",
      status = status,
      updatedAt = updatedAt,
      latestRunCompletedAt = latestRunCompletedAt,
      needsAttention = needsAttention,
      pendingRequestKind = pendingRequestKind,
    )
}
