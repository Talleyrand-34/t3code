package com.t3tools.peer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectChoiceTest {
  @Test
  fun `the projects the server named are in the filter`() {
    val choices =
      projectChoices(
        mapOf("project-1" to "proxmox-cluster", "project-2" to "t3code"),
        emptyMap(),
        emptyList(),
      )

    assertEquals(listOf("proxmox-cluster", "t3code"), choices.map { it.title })
  }

  @Test
  fun `a project whose threads are all put away keeps its place`() {
    val choices =
      projectChoices(
        mapOf("project-1" to "proxmox-cluster", "project-2" to "t3code"),
        emptyMap(),
        emptyList(),
      )

    assertEquals(listOf("project-1", "project-2"), choices.map { it.id })
  }

  @Test
  fun `a thread whose project the server did not name is still findable`() {
    val thread =
      ThreadSummary(
        id = "thread-1",
        title = "A thread",
        projectId = "project-3",
        projectTitle = "project-3",
        branch = "",
        status = "idle",
        updatedAt = "2026-12-11T09:00:00.000Z",
      )

    val choices = projectChoices(mapOf("project-1" to "t3code"), emptyMap(), listOf(thread))

    assertEquals(listOf("project-3", "t3code"), choices.map { it.title })
  }

  @Test
  fun `the server's name for a project is the one the filter shows`() {
    val thread =
      ThreadSummary(
        id = "thread-1",
        title = "A thread",
        projectId = "project-1",
        projectTitle = "a raw id",
        branch = "",
        status = "idle",
        updatedAt = "2026-12-11T09:00:00.000Z",
      )

    val choices = projectChoices(mapOf("project-1" to "t3code"), emptyMap(), listOf(thread))

    assertEquals(listOf("t3code"), choices.map { it.title })
  }

  @Test
  fun `a project is named once however many threads it has`() {
    val thread =
      ThreadSummary(
        id = "thread-1",
        title = "A thread",
        projectId = "project-1",
        projectTitle = "t3code",
        branch = "",
        status = "idle",
        updatedAt = "2026-12-11T09:00:00.000Z",
      )

    val choices = projectChoices(mapOf("project-1" to "t3code"), emptyMap(), listOf(thread, thread))

    assertEquals(1, choices.size)
  }

  @Test
  fun `two checkouts with the same name are told apart`() {
    val projects =
      listOf(
        ProjectChoice("project-1", "proxmox-cluster", "/home/asada/Documents/prod/proxmox-cluster"),
        ProjectChoice("project-2", "proxmox-cluster", "/home/asada/soft/infra/proxmox-cluster"),
      )

    val paths = distinguishingPaths(projects)

    assertEquals("Documents/prod", paths["project-1"])
    assertEquals("soft/infra", paths["project-2"])
  }

  @Test
  fun `a project that shares its name with nothing needs no path`() {
    val projects = listOf(ProjectChoice("project-1", "t3code", "/home/asada/Documents/prod/t3code"))

    assertTrue(distinguishingPaths(projects).isEmpty())
  }

  @Test
  fun `a project with no path of its own is left alone`() {
    val projects =
      listOf(
        ProjectChoice("project-1", "proxmox-cluster", ""),
        ProjectChoice("project-2", "proxmox-cluster", "/home/asada/soft/infra/proxmox-cluster"),
      )

    val paths = distinguishingPaths(projects)

    assertEquals(null, paths["project-1"])
    assertEquals("soft/infra", paths["project-2"])
  }
}
