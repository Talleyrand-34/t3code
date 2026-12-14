package com.t3tools.peer.net

import android.app.Application
import com.t3tools.peer.ui.PeerViewModel

/**
 * The app's one connection to the server.
 *
 * The screen and the background service share it, so the app keeps the same
 * session whether it is in front of the user or not.
 */
class PeerRuntime(application: Application) {
  /**
   * The state the screen shows and the connection behind it.
   *
   * It is made when the runtime is, not when it is first asked for: the view
   * model reaches for the service while it is being built, and a lazy would
   * have to be entered twice.
   */
  val viewModel = PeerViewModel(application)
}
