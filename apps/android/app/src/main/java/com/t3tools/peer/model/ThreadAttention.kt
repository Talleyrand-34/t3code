package com.t3tools.peer.model

/**
 * The threads that wait for the user, the way the desktop app finds them.
 *
 * A thread waits when it asks something itself. It also waits when a child it
 * owns asks: an approval from a subagent rolls up to the parent the child
 * belongs to, and a side chat asks the user of its parent directly. A
 * subagent's own question is the coordinator's to answer, so only approvals
 * roll up from one.
 */
object ThreadAttention {
  /** The ids of the threads that wait for the user. */
  fun awaitingUser(threads: Collection<ThreadSummary>): Set<String> {
    val byId = threads.associateBy { it.id }
    val waiting = mutableSetOf<String>()
    for (child in threads) {
      val kind = child.pendingRequestKind
      if (kind.isEmpty() || kind == AUTH_REFRESH) continue
      if (child.sideChat) {
        // A side chat asks the user of its parent, and its question counts too.
        if (child.parentThreadId.isNotEmpty()) waiting += child.parentThreadId
        continue
      }
      if (child.relationshipToParent != "subagent") continue
      // A provider-native subagent asks on its parent, so the parent knows.
      if (child.creationSource == "provider") continue
      // A request that outlived its run is not asked of anyone any more.
      if (!child.runIsLive) continue
      // The coordinator answers a subagent's question; only an approval waits
      // for the user.
      if (kind == "user_input") continue
      rollUp(waiting, byId, child.parentThreadId, mutableSetOf(child.id))
    }
    return waiting
  }

  /** Marks the parent of a child, and the parents above it, as waiting. */
  private fun rollUp(
    waiting: MutableSet<String>,
    byId: Map<String, ThreadSummary>,
    firstParentId: String,
    seen: MutableSet<String>,
  ) {
    var parentId = firstParentId
    while (parentId.isNotEmpty() && seen.add(parentId)) {
      waiting += parentId
      val parent = byId[parentId] ?: return
      parentId =
        if (parent.relationshipToParent == "subagent" || parent.sideChat) {
          parent.parentThreadId
        } else {
          ""
        }
    }
  }

  /** The kind of request that refreshes the provider's own credentials. */
  private const val AUTH_REFRESH = "auth_refresh"
}
