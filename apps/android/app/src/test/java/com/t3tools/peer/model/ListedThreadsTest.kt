package com.t3tools.peer.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ListedThreadsTest {
  @Test
  fun `the threads of every server are in one list`() {
    val laptop = thread(id = "thread-1", environmentId = "laptop", status = "running")
    val cluster = thread(id = "thread-2", environmentId = "cluster", status = "idle")

    val rows = orderListedThreads(listOf(laptop, cluster), emptySet())

    assertEquals(listOf("thread-1", "thread-2"), rows.map { it.id })
  }

  @Test
  fun `the working threads of every server come first`() {
    val laptop = thread(id = "thread-1", environmentId = "laptop", status = "idle")
    val cluster = thread(id = "thread-2", environmentId = "cluster", status = "running")

    val rows = orderListedThreads(listOf(laptop, cluster), emptySet())

    assertEquals(listOf("thread-2", "thread-1"), rows.map { it.id })
  }

  @Test
  fun `a thread the user put away stays out`() {
    val kept = thread(id = "thread-1", environmentId = "laptop")
    val away = thread(id = "thread-2", environmentId = "laptop")

    val rows = orderListedThreads(listOf(kept, away), setOf(threadKey(away)))

    assertEquals(listOf("thread-1"), rows.map { it.id })
  }

  @Test
  fun `a thread that is put away on one server does not hide the same id on another`() {
    val laptop = thread(id = "thread-1", environmentId = "laptop")
    val cluster = thread(id = "thread-1", environmentId = "cluster")

    val rows = orderListedThreads(listOf(laptop, cluster), setOf(threadKey(laptop)))

    assertEquals(listOf("thread-1"), rows.map { it.id })
    assertEquals("cluster", rows.single().environmentId)
  }

  @Test
  fun `a subagent lives inside its parent and not in the list`() {
    val parent = thread(id = "thread-1", environmentId = "laptop")
    val child =
      thread(
        id = "thread-2",
        environmentId = "laptop",
        relationshipToParent = "subagent",
        parentThreadId = "thread-1",
      )

    val rows = orderListedThreads(listOf(parent, child), emptySet())

    assertEquals(listOf("thread-1"), rows.map { it.id })
  }

  private fun thread(
    id: String,
    environmentId: String,
    status: String = "idle",
    relationshipToParent: String = "",
    parentThreadId: String = "",
  ): ThreadSummary =
    ThreadSummary(
      id = id,
      title = "A thread",
      projectId = "project-1",
      projectTitle = "A project",
      branch = "",
      status = status,
      updatedAt = "2026-12-11T09:00:00.000Z",
      isListed = relationshipToParent != "subagent",
      parentThreadId = parentThreadId,
      relationshipToParent = relationshipToParent,
      environmentId = environmentId,
    )
}
