package com.t3tools.peer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadAttentionTest {
  @Test
  fun `a thread that asks something itself does not wait for a child`() {
    // A thread's own request is the parser's business; this names the threads
    // that wait because of what a child of them asks.
    val parent = thread(id = "parent", pendingRequestKind = "dynamic_tool_call")

    assertEquals(emptySet<String>(), ThreadAttention.awaitingUser(listOf(parent)))
  }

  @Test
  fun `an approval from a subagent makes the parent wait`() {
    val parent = thread(id = "parent", status = "running")
    val child =
      thread(
        id = "child",
        status = "waiting",
        activityRunStatus = "waiting",
        pendingRequestKind = "dynamic_tool_call",
        parentThreadId = "parent",
        relationshipToParent = "subagent",
      )

    assertEquals(setOf("parent"), ThreadAttention.awaitingUser(listOf(parent, child)))
  }

  @Test
  fun `a question from a subagent does not wait for the user`() {
    // The coordinator answers a subagent's question, so the parent does not wait.
    val parent = thread(id = "parent", status = "running")
    val child =
      thread(
        id = "child",
        status = "waiting",
        activityRunStatus = "waiting",
        pendingRequestKind = "user_input",
        parentThreadId = "parent",
        relationshipToParent = "subagent",
      )

    assertEquals(emptySet<String>(), ThreadAttention.awaitingUser(listOf(parent, child)))
  }

  @Test
  fun `a side chat asks the user of its parent`() {
    val parent = thread(id = "parent", status = "running")
    val sideChat =
      thread(
        id = "side",
        status = "waiting",
        activityRunStatus = "waiting",
        pendingRequestKind = "user_input",
        parentThreadId = "parent",
        sideChat = true,
      )

    assertEquals(setOf("parent"), ThreadAttention.awaitingUser(listOf(parent, sideChat)))
  }

  @Test
  fun `an approval rolls up the whole chain of parents`() {
    val grandparent = thread(id = "grandparent")
    val parent =
      thread(
        id = "parent",
        parentThreadId = "grandparent",
        relationshipToParent = "subagent",
      )
    val child =
      thread(
        id = "child",
        status = "waiting",
        activityRunStatus = "waiting",
        pendingRequestKind = "dynamic_tool_call",
        parentThreadId = "parent",
        relationshipToParent = "subagent",
      )

    assertEquals(
      setOf("parent", "grandparent"),
      ThreadAttention.awaitingUser(listOf(grandparent, parent, child)),
    )
  }

  @Test
  fun `a request whose run ended waits for nobody`() {
    val parent = thread(id = "parent", status = "running")
    val child =
      thread(
        id = "child",
        status = "completed",
        pendingRequestKind = "dynamic_tool_call",
        parentThreadId = "parent",
        relationshipToParent = "subagent",
      )

    assertEquals(emptySet<String>(), ThreadAttention.awaitingUser(listOf(parent, child)))
  }

  @Test
  fun `a provider-native subagent asks on its parent`() {
    val parent = thread(id = "parent", status = "running")
    val child =
      thread(
        id = "child",
        status = "waiting",
        activityRunStatus = "waiting",
        pendingRequestKind = "dynamic_tool_call",
        parentThreadId = "parent",
        relationshipToParent = "subagent",
        creationSource = "provider",
      )

    assertEquals(emptySet<String>(), ThreadAttention.awaitingUser(listOf(parent, child)))
  }

  @Test
  fun `a refresh of the provider's own credentials waits for nobody`() {
    val parent = thread(id = "parent", pendingRequestKind = "auth_refresh")

    assertEquals(emptySet<String>(), ThreadAttention.awaitingUser(listOf(parent)))
  }

  private fun thread(
    id: String,
    status: String = "idle",
    activityRunStatus: String = "",
    pendingRequestKind: String = "",
    parentThreadId: String = "",
    relationshipToParent: String = "",
    sideChat: Boolean = false,
    creationSource: String = "user",
  ): ThreadSummary =
    ThreadSummary(
      id = id,
      title = "A thread",
      projectId = "project-1",
      projectTitle = "A project",
      branch = "",
      status = status,
      updatedAt = "2026-12-11T09:00:00.000Z",
      parentThreadId = parentThreadId,
      relationshipToParent = relationshipToParent,
      sideChat = sideChat,
      creationSource = creationSource,
      pendingRequestKind = pendingRequestKind,
      activityRunStatus = activityRunStatus,
      needsAttention = pendingRequestKind.isNotEmpty(),
    )
}
