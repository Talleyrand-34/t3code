package com.t3tools.peer.ui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.t3tools.peer.MainActivity
import com.t3tools.peer.R
import com.t3tools.peer.model.AlertSummary
import com.t3tools.peer.model.ThreadAlert
import com.t3tools.peer.model.ThreadActivityRow
import com.t3tools.peer.model.ThreadPhase

/**
 * The notifications the app posts.
 *
 * Two kinds, on two channels. An alert says the agent needs the user, or that
 * its work ended; it is the only kind that makes a sound. The activity card
 * says what the agent is doing right now and is the app's way of staying
 * connected in the background, so it never makes a sound either.
 *
 * The words are the ones the official app uses, so a notification from this
 * client reads the same as one from the full app.
 */
object PeerNotifications {
  /** The channel the alerts live in. */
  const val ALERT_CHANNEL = "t3-peer-alerts"

  /** The channel the activity card lives in. */
  const val ACTIVITY_CHANNEL = "t3-peer-activity"

  /** The tag every alert carries, so the app can take them all away at once. */
  private const val ALERT_TAG = "t3-peer-alert"

  /** The tag the group summary of an alert group carries. */
  private const val ALERT_SUMMARY_TAG = "t3-peer-alert-summary"

  /** What an alert carries, so the app can rebuild its state after a restart. */
  private const val EXTRA_THREAD_ID = "t3.threadId"

  /** The thread an alert is about, so a group summary can name it. */
  private const val EXTRA_THREAD_TITLE = "t3.threadTitle"

  /** The project an alert is about. */
  private const val EXTRA_PROJECT = "t3.projectTitle"

  /** The phase an alert is about. */
  private const val EXTRA_PHASE = "t3.phase"

  /**
   * The alerts the app has posted.
   *
   * The system does not know about a notification the moment it is posted, so
   * the group summary is built from what the app knows rather than from what
   * the system has already been told.
   */
  private val posted = mutableMapOf<String, ThreadAlert>()

  /** One activity card at a time. A foreground service posts it under this id. */
  const val ACTIVITY_ID = 73001

  /** Makes sure the channels exist, so a notification is not dropped. */
  fun ensureChannels(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannels(
      listOf(
        NotificationChannel(ALERT_CHANNEL, "Agent alerts", NotificationManager.IMPORTANCE_HIGH),
        NotificationChannel(ACTIVITY_CHANNEL, "Ongoing agent activity", NotificationManager.IMPORTANCE_LOW),
      ),
    )
  }

  /** Whether the user has let the app post notifications. */
  fun allowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

  /**
   * Says that the agent needs the user, or that its work ended.
   *
   * Each thread gets its own notification, so one thread's news never hides
   * another's. Threads that wait together share a group, and the group gets a
   * summary naming them, so the shade shows how many there are.
   */
  fun postAlerts(context: Context, alerts: List<ThreadAlert>) {
    if (alerts.isEmpty() || !allowed(context)) return
    ensureChannels(context)
    val manager = NotificationManagerCompat.from(context)
    for (alert in alerts) {
      val group = AlertSummary.groupOf(alert)
      val body = "${alert.phase.status}: ${alert.projectTitle}"
      val notification =
        base(context, ALERT_CHANNEL)
          .setContentTitle(alert.threadTitle)
          .setContentText(body)
          .setStyle(NotificationCompat.BigTextStyle().bigText(body))
          .setGroup(group)
          .setAutoCancel(true)
          .setContentIntent(openThread(context, alert.threadId))
          .addExtras(
            android.os.Bundle().apply {
              putString(EXTRA_THREAD_ID, alert.threadId)
              putString(EXTRA_THREAD_TITLE, alert.threadTitle)
              putString(EXTRA_PROJECT, alert.projectTitle)
              putString(EXTRA_PHASE, alert.phase.name)
            },
          )
          .build()
      manager.notify(ALERT_TAG, alert.threadId.hashCode(), notification)
      posted[alert.threadId] = alert
    }
    postSummaries(context, manager)
  }

  /**
   * Remembers the alerts that are already on screen.
   *
   * The app starts again when the user comes back, and the alerts it posted
   * before are still there, so it reads them back before it adds to them.
   */
  fun restore(context: Context) {
    val manager = NotificationManagerCompat.from(context)
    for (notification in manager.activeNotifications) {
      if (notification.tag != ALERT_TAG) continue
      val extras = notification.notification.extras
      val threadId = extras.getString(EXTRA_THREAD_ID).orEmpty()
      val title = extras.getString(EXTRA_THREAD_TITLE).orEmpty()
      val project = extras.getString(EXTRA_PROJECT).orEmpty()
      val phase =
        extras.getString(EXTRA_PHASE)?.let { name ->
          ThreadPhase.values().firstOrNull { it.name == name }
        }
      if (threadId.isEmpty() || title.isEmpty() || phase == null) continue
      posted[threadId] =
        ThreadAlert(
          threadId = threadId,
          threadTitle = title,
          projectTitle = project,
          phase = phase,
        )
    }
  }

  /** Takes one thread's alert away, for work the user has seen. */
  fun clearAlert(context: Context, threadId: String) {
    val manager = NotificationManagerCompat.from(context)
    manager.cancel(ALERT_TAG, threadId.hashCode())
    if (posted.remove(threadId) != null) postSummaries(context, manager)
  }

  /** Takes every alert away, for work the user has seen. */
  fun clearAlerts(context: Context) {
    val manager = NotificationManagerCompat.from(context)
    posted.clear()
    manager.activeNotifications
      .filter { notification ->
        notification.tag == ALERT_TAG || notification.tag?.startsWith("$ALERT_SUMMARY_TAG:") == true
      }
      .forEach { notification ->
        notification.tag?.let { tag -> manager.cancel(tag, notification.id) }
      }
  }

  /**
   * The card that says what the agent is doing.
   *
   * The service that keeps the app alive posts it as its foreground
   * notification, and reposts it as the agent's work changes.
   */
  fun activityNotification(
    context: Context,
    label: String,
    rows: List<ThreadActivityRow>,
  ): android.app.Notification {
    ensureChannels(context)
    val working = rows.count { it.phase == ThreadPhase.WORKING || it.phase == ThreadPhase.CONNECTING }
    val waiting = rows.count { it.phase == ThreadPhase.NEEDS_APPROVAL || it.phase == ThreadPhase.NEEDS_INPUT }
    val title =
      when {
        rows.isEmpty() -> if (label.isEmpty()) "T3 Peer" else "Connected to $label"
        waiting > 0 && working > 0 -> "$working working · $waiting need you"
        waiting > 0 -> "$waiting need you"
        else -> "$working working"
      }
    val text =
      rows.joinToString("\n") { row ->
        "${row.phase.status} ${row.title} · ${row.projectTitle}"
      }
    // The shade shows one line until the card is opened, so the first thread
    // stands for the rest, and the count says how many there are.
    val builder =
      base(context, ACTIVITY_CHANNEL)
        .setContentTitle(title)
        .setContentText(text.substringBefore('\n').ifEmpty { title })
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
    if (rows.size > 1) {
      val projects = rows.map { it.projectTitle }.distinct()
      builder.setSubText(
        listOfNotNull(projects.singleOrNull(), "${rows.size} threads").joinToString(" · "),
      )
    }
    return builder
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setShowWhen(false)
      .setContentIntent(openApp(context))
      .build()
  }

  /**
   * The summary of a group, when a group holds more than one alert.
   *
   * It names the threads, so the shade says how many are waiting without the
   * reader opening each one. It is silent: the alerts themselves made the noise.
   */
  private fun postSummaries(context: Context, manager: NotificationManagerCompat) {
    for (group in posted.values.map { AlertSummary.groupOf(it) }.distinct()) {
      val inGroup = posted.values.filter { AlertSummary.groupOf(it) == group }
      val summaryTag = "$ALERT_SUMMARY_TAG:$group"
      val summary = AlertSummary.of(inGroup)
      if (summary == null) {
        manager.activeNotifications
          .filter { it.tag == summaryTag }
          .forEach { notification ->
            notification.tag?.let { tag -> manager.cancel(tag, notification.id) }
          }
        continue
      }
      val style = NotificationCompat.InboxStyle()
      summary.lines.forEach { line -> style.addLine(line) }
      val notification =
        base(context, ALERT_CHANNEL)
          .setContentTitle(summary.title)
          .setStyle(style)
          .setGroup(group)
          .setGroupSummary(true)
          .setSilent(true)
          .setAutoCancel(true)
          .setContentIntent(openApp(context))
          .build()
      manager.notify(summaryTag, 0, notification)
    }
  }

  private fun base(context: Context, channel: String): NotificationCompat.Builder =
    NotificationCompat.Builder(context, channel)
      .setSmallIcon(R.drawable.t3_mark)
      .setPriority(
        if (channel == ALERT_CHANNEL) {
          NotificationCompat.PRIORITY_HIGH
        } else {
          NotificationCompat.PRIORITY_LOW
        },
      )
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

  /** Opens the thread the alert is about. */
  private fun openThread(context: Context, threadId: String): PendingIntent {
    val intent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(MainActivity.EXTRA_THREAD_ID, threadId)
      }
    return PendingIntent.getActivity(
      context,
      threadId.hashCode(),
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  /** Opens the app itself. */
  private fun openApp(context: Context): PendingIntent {
    val intent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    return PendingIntent.getActivity(
      context,
      0,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}
