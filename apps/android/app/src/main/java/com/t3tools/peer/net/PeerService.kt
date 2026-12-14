package com.t3tools.peer.net

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import com.t3tools.peer.PeerApplication
import com.t3tools.peer.model.ThreadActivityRow
import com.t3tools.peer.ui.PeerNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the app connected while it is in the background.
 *
 * Android stops an app that is not in front of the user, and with it the
 * connection that carries the agent's work. A foreground service is the one
 * thing the system leaves alone, so the connection lives here and the card in
 * the notification shade says that it is there.
 *
 * The card is the foreground notification itself, so the service reposts it
 * whenever the agent's work changes.
 */
class PeerService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  /** The watcher of the agent's work, so it is only started once. */
  private var watcher: Job? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val viewModel = (application as PeerApplication).runtime.viewModel
    postCard(viewModel.environmentLabel, viewModel.activityRows)
    if (watcher == null) {
      watcher =
        scope.launch {
          snapshotFlow { viewModel.environmentLabel to viewModel.activityRows }
            .collect { (label, rows) -> postCard(label, rows) }
        }
    }
    // The service is restarted after the system takes the app away, and the
    // connection it carries picks up where it left off.
    return START_STICKY
  }

  override fun onDestroy() {
    watcher = null
    scope.cancel()
    super.onDestroy()
  }

  /**
   * Puts the card up as the foreground notification.
   *
   * Android 14 and later want to be told which kind of service this is, so
   * the kind in the manifest is named here as well.
   */
  private fun postCard(label: String, rows: List<ThreadActivityRow>) {
    val notification = card(label, rows)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(
        PeerNotifications.ACTIVITY_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
      )
    } else {
      startForeground(PeerNotifications.ACTIVITY_ID, notification)
    }
  }

  private fun card(label: String, rows: List<ThreadActivityRow>) =
    PeerNotifications.activityNotification(this, label, rows)
}
