package com.t3tools.peer

import android.app.Application
import com.t3tools.peer.net.PeerRuntime

/**
 * The peer client.
 *
 * It holds the connection to the server, which outlives the screen: the
 * background service and the app share it, so the agent's work reaches the
 * phone whether the user is looking at it or not.
 */
class PeerApplication : Application() {
  /** The connection the screen and the service share. */
  val runtime: PeerRuntime by lazy { PeerRuntime(this) }
}
