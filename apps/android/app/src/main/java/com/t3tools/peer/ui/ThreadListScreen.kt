package com.t3tools.peer.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.t3tools.peer.model.ProjectChoice
import com.t3tools.peer.model.ProjectIdentity
import com.t3tools.peer.model.SearchSource
import com.t3tools.peer.model.ThreadListRow
import com.t3tools.peer.model.ThreadState
import com.t3tools.peer.model.ThreadSummary
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ThreadListScreen(viewModel: PeerViewModel, modifier: Modifier = Modifier) {
  val palette = LocalPeerPalette.current
  val rows = viewModel.threadRows
  val listState = rememberLazyListState()
  var actionsFor by remember { mutableStateOf<ThreadSummary?>(null) }

  // A thread that arrives goes to the top of the list, but the list keeps the row
  // it was showing, so the new one lands above the screen. When the reader is at
  // the top, the list follows them there.
  val topThreadId = rows.firstOrNull()?.thread?.id
  LaunchedEffect(topThreadId) {
    if (topThreadId != null && listState.firstVisibleItemIndex == 0) {
      listState.scrollToItem(0)
    }
  }
  Surface(modifier = modifier.fillMaxSize(), color = palette.screen) {
    Box(modifier = Modifier.fillMaxSize()) {
      Column(modifier = Modifier.fillMaxSize()) {
      Header(
        environmentLabel = viewModel.environmentLabel,
        attentionCount = viewModel.attentionCount,
        onDisconnect = viewModel::disconnect,
        onSettings = viewModel::showSettings,
      )
      SearchField(
        query = viewModel.searchQuery,
        onQueryChange = { viewModel.updateSearchQuery(it) },
      )
      ProjectFilter(
        projects = viewModel.projects,
        paths = viewModel.projectPaths,
        selectedProjectId = viewModel.selectedProjectId,
        onSelect = { viewModel.selectProject(it) },
      )
      if (viewModel.threads.isEmpty()) {
        Column(
          modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text("No threads yet", style = MaterialTheme.typography.titleMedium)
          Text(
            "Threads on this server will show up here.",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
          )
        }
      } else if (rows.isEmpty()) {
        Column(
          modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text("No threads match", style = MaterialTheme.typography.titleMedium)
          Text(
            "Nothing here answers to that search.",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
          )
        }
      } else {
        val counts = remember(rows) { rows.groupingBy { it.state }.eachCount() }
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize(),
          contentPadding = bottomPadding(),
        ) {
          itemsIndexed(rows, key = { _, row -> "${row.state.name}:${row.thread.id}" }) { index, row ->
            val firstOfGroup = rows.getOrNull(index - 1)?.state != row.state
            if (firstOfGroup) {
              GroupHeader(
                state = row.state,
                count = counts[row.state] ?: 0,
                collapsed = row.state in viewModel.collapsedGroups,
                onToggle = { viewModel.toggleGroup(row.state) },
              )
            }
            if (row.state !in viewModel.collapsedGroups) {
              ThreadRow(
                row = row,
                onOpen = { viewModel.openThread(row.thread) },
                onHold = { actionsFor = row.thread },
              )
            }
          }
        }
      }
      NoticeBar(
        notice = viewModel.notice,
        onUndo = viewModel::undoNotice,
      )
      }
      FloatingActionButton(
        onClick = viewModel::showNewThread,
        containerColor = palette.primary,
        contentColor = palette.onPrimary,
        modifier =
          Modifier
            .align(Alignment.BottomEnd)
            .padding(16.dp)
            .navigationBarsPadding(),
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Start a new thread")
      }
    }
  }
  actionsFor?.let { thread ->
    ThreadActionsSheet(
      thread = thread,
      onDismiss = { actionsFor = null },
      onArchive = { viewModel.setThreadArchived(thread, true); actionsFor = null },
      onRename = { title -> viewModel.renameThread(thread, title); actionsFor = null },
      onSnooze = { viewModel.setThreadSnoozed(thread, true); actionsFor = null },
      onMarkUnread = { viewModel.markThreadUnread(thread); actionsFor = null },
      onDelete = { viewModel.deleteThread(thread); actionsFor = null },
    )
  }
  if (viewModel.newThreadVisible) {
    NewThreadSheet(viewModel)
  }
}

@Composable
private fun Header(
  environmentLabel: String,
  attentionCount: Int,
  onDisconnect: () -> Unit,
  onSettings: () -> Unit,
) {
  val palette = LocalPeerPalette.current
  Row(
    modifier =
      Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 18.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      "T3 Peer",
      fontSize = 21.sp,
      fontWeight = FontWeight.SemiBold,
      color = palette.foreground,
    )
    Spacer(Modifier.width(8.dp))
    Text(
      "DIRECT",
      fontSize = 10.sp,
      fontWeight = FontWeight.SemiBold,
      letterSpacing = 1.sp,
      color = palette.muted,
      modifier =
        Modifier
          .clip(RoundedCornerShape(4.dp))
          .background(palette.grouped)
          .padding(horizontal = 6.dp, vertical = 2.dp),
    )
    Spacer(Modifier.weight(1f))
    if (attentionCount > 0) {
      Text(
        "$attentionCount need you",
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = palette.danger,
        modifier =
          Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(palette.grouped)
            .padding(horizontal = 8.dp, vertical = 4.dp),
      )
      Spacer(Modifier.width(8.dp))
    }
    if (environmentLabel.isNotEmpty()) {
      Text(
        environmentLabel,
        style = MaterialTheme.typography.labelMedium,
        color = palette.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.width(4.dp))
    }
    IconButton(onClick = onDisconnect) {
      Icon(
        Icons.AutoMirrored.Filled.Logout,
        contentDescription = "Disconnect",
        tint = palette.muted,
      )
    }
    IconButton(onClick = onSettings) {
      Icon(
        Icons.Filled.Settings,
        contentDescription = "Settings",
        tint = palette.muted,
      )
    }
  }
}

/** Where the user types what to look for. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
  val palette = LocalPeerPalette.current
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(palette.grouped)
        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      Icons.Filled.Search,
      contentDescription = null,
      tint = palette.muted,
      modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(8.dp))
    Box(modifier = Modifier.weight(1f).padding(vertical = 10.dp)) {
      if (query.isEmpty()) {
        Text(
          "Search threads and messages",
          fontSize = 15.sp,
          color = palette.muted,
        )
      }
      BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle =
          androidx.compose.ui.text.TextStyle(fontSize = 15.sp, color = palette.foreground),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(palette.primary),
        modifier = Modifier.fillMaxWidth(),
      )
    }
    if (query.isNotEmpty()) {
      IconButton(onClick = { onQueryChange("") }) {
        Icon(
          Icons.Filled.Close,
          contentDescription = "Clear the search",
          tint = palette.muted,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

/**
 * The projects the list can be narrowed to.
 *
 * The row is always there, so the reader can see that the list is narrowed and
 * widen it again. The "All" chip stands outside the scroll, so the way back to
 * every project is on the screen whatever was picked.
 */
@Composable
private fun ProjectFilter(
  projects: List<ProjectChoice>,
  paths: Map<String, String>,
  selectedProjectId: String?,
  onSelect: (String?) -> Unit,
) {
  val rowState = rememberLazyListState()
  // The project that is picked is brought into sight, so the narrow one is
  // never a name that has scrolled away.
  LaunchedEffect(selectedProjectId) {
    val index = projects.indexOfFirst { it.id == selectedProjectId }
    if (index >= 0) rowState.scrollToItem(index)
  }
  if (projects.isEmpty()) return
  Row(
    modifier = Modifier.fillMaxWidth().padding(top = 10.dp, start = 20.dp, end = 20.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    ProjectChip(
      label = "All",
      path = "",
      selected = selectedProjectId == null,
      onClick = { onSelect(null) },
    )
    LazyRow(
      state = rowState,
      modifier = Modifier.weight(1f),
      contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 0.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      items(projects, key = { it.id }) { project ->
        ProjectChip(
          label = project.title,
          path = paths[project.id].orEmpty(),
          selected = selectedProjectId == project.id,
          onClick = { onSelect(project.id) },
        )
      }
    }
  }
}

/**
 * A project's name, and where it lives when another project shares the name.
 *
 * Two checkouts can be called the same thing, and the reader has to know which
 * one the list is narrowed to.
 */
@Composable
private fun ProjectChip(
  label: String,
  path: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val palette = LocalPeerPalette.current
  Column(
    modifier =
      Modifier
        .clip(RoundedCornerShape(12.dp))
        .background(if (selected) palette.primary else palette.grouped)
        .clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 6.dp),
  ) {
    Text(
      label,
      fontSize = 13.sp,
      color = if (selected) palette.onPrimary else palette.foreground,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (path.isNotEmpty()) {
      Text(
        path,
        fontSize = 10.sp,
        color = if (selected) palette.onPrimary else palette.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/** A short notice about what just happened, with a way to take it back. */
@Composable
private fun NoticeBar(notice: String?, onUndo: () -> Unit) {
  if (notice == null) return
  val palette = LocalPeerPalette.current
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(palette.grouped)
        .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      notice,
      style = MaterialTheme.typography.bodySmall,
      color = palette.foreground,
      modifier = Modifier.weight(1f),
    )
    Text(
      "Undo",
      style = MaterialTheme.typography.labelMedium,
      color = palette.primary,
      modifier = Modifier.clickable(onClick = onUndo).padding(start = 12.dp),
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThreadRow(row: ThreadListRow, onOpen: () -> Unit, onHold: () -> Unit) {
  val palette = LocalPeerPalette.current
  val thread = row.thread
  val status = rowLabel(row)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .combinedClickable(onClick = onOpen, onLongClick = onHold)
        .padding(horizontal = 20.dp, vertical = 9.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      ProjectBadge(thread.projectTitle)
      Spacer(Modifier.width(7.dp))
      Text(
        thread.projectTitle,
        style = MaterialTheme.typography.labelMedium,
        color = palette.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (thread.environmentLabel.isNotEmpty()) {
        Spacer(Modifier.width(7.dp))
        Text(
          thread.environmentLabel,
          style = MaterialTheme.typography.labelMedium,
          color = palette.muted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.weight(1f))
      Text(
        relativeTime(thread.updatedAt),
        style = MaterialTheme.typography.labelMedium,
        color = palette.muted,
      )
    }
    Row(verticalAlignment = Alignment.Top) {
      Text(
        thread.title,
        fontSize = 16.sp,
        color = palette.foreground,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      if (status != null) {
        Spacer(Modifier.width(8.dp))
        Text(
          status,
          style = MaterialTheme.typography.labelMedium,
          color = statusColor(thread.runStatus, palette),
          modifier = Modifier.padding(top = 3.dp),
        )
      }
      if (thread.needsAttention) {
        Spacer(Modifier.width(8.dp))
        Box(
          modifier =
            Modifier
              .size(8.dp)
              .clip(CircleShape)
              .background(palette.danger)
              .padding(top = 6.dp),
        )
      }
    }
    if (row.source == SearchSource.MESSAGE && row.snippet.isNotEmpty()) {
      Text(
        row.snippet,
        style = MaterialTheme.typography.bodySmall,
        color = palette.muted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (thread.branch.isNotEmpty()) {
      Text(
        thread.branch,
        style = MaterialTheme.typography.labelMedium,
        color = palette.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

private fun statusColor(status: String, palette: PeerPalette) =
  when (status) {
    "waiting", "failed" -> palette.danger
    "interrupted", "cancelled", "idle" -> palette.muted
    else -> palette.primary
  }

/** The group's name, as the desktop app heads its sections, with a fold for it. */
@Composable
private fun GroupHeader(
  state: ThreadState,
  count: Int,
  collapsed: Boolean,
  onToggle: () -> Unit,
) {
  val palette = LocalPeerPalette.current
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier
        .fillMaxWidth()
        .clickable(onClick = onToggle)
        .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp),
  ) {
    Text(
      groupName(state),
      style = MaterialTheme.typography.labelMedium,
      fontWeight = FontWeight.SemiBold,
      color = palette.muted,
    )
    Spacer(Modifier.width(6.dp))
    Text(
      count.toString(),
      style = MaterialTheme.typography.labelMedium,
      color = palette.muted,
      modifier = Modifier.weight(1f),
    )
    Text(
      if (collapsed) "Show" else "Hide",
      style = MaterialTheme.typography.labelMedium,
      color = palette.primary,
    )
  }
}

/** The group's name, as the desktop app heads its sections. */
private fun groupName(state: ThreadState): String =
  when (state) {
    ThreadState.WORKING -> "Working"
    ThreadState.ATTENTION -> "Needs you"
    ThreadState.FINISHED -> "Finished"
    ThreadState.IDLE -> "Idle"
    ThreadState.SETTLED -> "Settled"
  }

/** The project's square mark, as the official app shows beside a thread. */
@Composable
private fun ProjectBadge(projectTitle: String) {
  val palette = LocalPeerPalette.current
  val identity = ProjectIdentity.of(projectTitle)
  val color = palette.projectColors.getOrElse(identity.colorIndex) { palette.foreground }
  Box(
    modifier = Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)).background(color),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      identity.monogram,
      fontSize = 9.sp,
      fontWeight = FontWeight.Bold,
      color = palette.screen,
    )
  }
}

private fun bottomPadding() = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)
