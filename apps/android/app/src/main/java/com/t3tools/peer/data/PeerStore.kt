package com.t3tools.peer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.t3tools.peer.model.FollowUpBehavior
import com.t3tools.peer.model.PeerAppearance
import com.t3tools.peer.model.ThreadState
import com.t3tools.peer.net.PeerEndpoints
import org.json.JSONArray
import org.json.JSONObject

/**
 * A server the app is paired with, and the session that server granted.
 */
data class ServerPairing(val serverInput: String, val bearerToken: String)

/**
 * Remembers the servers and the sessions they granted. The pairing code is never
 * stored: it works once, and the session it mints lasts longer.
 *
 * The session is a bearer credential, so it lives in encrypted storage rather than
 * in plain preferences.
 */
class PeerStore(context: Context) {
  private val preferences =
    EncryptedSharedPreferences.create(
      context,
      "t3-peer",
      MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build(),
      EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
      EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

  /**
   * The servers the app is paired with.
   *
   * There can be more than one, so the phone can follow the work on every
   * machine the user drives, the way the desktop app does.
   */
  var pairings: List<ServerPairing>
    get() {
      val stored = preferences.getString(PAIRINGS_KEY, null)
      if (stored != null) return readPairings(stored)
      // The app used to keep one server, and it is still paired with it.
      val address = preferences.getString(SERVER_KEY, "").orEmpty()
      val token = preferences.getString(TOKEN_KEY, null).orEmpty()
      if (address.isEmpty() || token.isEmpty()) return emptyList()
      val canonical = PeerEndpoints.parse(address, "")?.httpBaseUrl ?: address
      return listOf(ServerPairing(canonical, token))
    }
    set(value) {
      val array = JSONArray()
      for (pairing in value) {
        array.put(
          JSONObject().put("serverInput", pairing.serverInput).put("bearerToken", pairing.bearerToken),
        )
      }
      commit { putString(PAIRINGS_KEY, array.toString()) }
    }

  private fun readPairings(stored: String): List<ServerPairing> =
    runCatching { JSONArray(stored) }.getOrNull()?.let { array ->
      (0 until array.length()).mapNotNull { index ->
        val entry = array.optJSONObject(index) ?: return@mapNotNull null
        val address = entry.optString("serverInput")
        val token = entry.optString("bearerToken")
        if (address.isEmpty() || token.isEmpty()) null else ServerPairing(address, token)
      }
    } ?: emptyList()

  /** Keeps the session a server granted, and forgets the one it had before. */
  fun rememberPairing(serverInput: String, bearerToken: String) {
    val others = pairings.filterNot { it.serverInput == serverInput }
    pairings = others + ServerPairing(serverInput, bearerToken)
  }

  /** Forgets one server, and the session it granted. */
  fun forgetPairing(serverInput: String) {
    pairings = pairings.filterNot { it.serverInput == serverInput }
  }

  /** The session the app holds for a server, if it holds one. */
  fun tokenFor(serverInput: String): String? =
    pairings.firstOrNull { it.serverInput == serverInput }?.bearerToken

  /** The address the form offers: the last server that was paired. */
  val lastServerInput: String
    get() = pairings.lastOrNull()?.serverInput.orEmpty()

  fun forgetSession() {
    pairings = emptyList()
  }

  /** How the app paints itself. */
  var appearance: PeerAppearance
    get() = PeerAppearance.fromStorage(preferences.getString(APPEARANCE_KEY, null))
    set(value) = commit { putString(APPEARANCE_KEY, value.storageValue) }

  /** What happens to a message sent while the agent is working. */
  var followUpBehavior: FollowUpBehavior
    get() = FollowUpBehavior.fromStorage(preferences.getString(FOLLOW_UP_KEY, null))
    set(value) = commit { putString(FOLLOW_UP_KEY, value.storageValue) }

  /** The words the user wrote for a thread, so they survive leaving it. */
  fun draftFor(threadId: String): String =
    preferences.getString(DRAFT_KEY_PREFIX + threadId, "").orEmpty()

  /** Keeps the words the user wrote for a thread. */
  fun setDraftFor(threadId: String, text: String) {
    commit {
      if (text.isBlank()) remove(DRAFT_KEY_PREFIX + threadId) else putString(DRAFT_KEY_PREFIX + threadId, text)
    }
  }

  /** Whether the app posts a notification when the agent needs the user. */
  var notificationsEnabled: Boolean
    get() = preferences.getBoolean(NOTIFICATIONS_KEY, true)
    set(value) = commit { putBoolean(NOTIFICATIONS_KEY, value) }

  /**
   * The groups of the list the reader folded away.
   *
   * The settled group starts folded away: it is the group the reader comes to
   * last, and it is the largest.
   */
  var collapsedGroups: Set<ThreadState>
    get() {
      val stored = preferences.getStringSet(COLLAPSED_GROUPS_KEY, null) ?: return setOf(ThreadState.SETTLED)
      return stored.mapNotNull { name -> ThreadState.entries.firstOrNull { it.name == name } }.toSet()
    }
    set(value) = commit { putStringSet(COLLAPSED_GROUPS_KEY, value.map { it.name }.toSet()) }

  /**
   * Writes straight to disk. An update force-stops the app, and a write still
   * waiting in the queue would go with it, taking the pairing with it.
   */
  private inline fun commit(write: SharedPreferences.Editor.() -> Unit) {
    preferences.edit().apply(write).commit()
  }

  private companion object {
    const val PAIRINGS_KEY = "pairings"
    /** The one server the app used to keep, read once for the pairing it still holds. */
    const val SERVER_KEY = "server"
    const val TOKEN_KEY = "bearerToken"
    const val APPEARANCE_KEY = "appearance"
    const val FOLLOW_UP_KEY = "followUpBehavior"
    const val NOTIFICATIONS_KEY = "notifications"
    const val COLLAPSED_GROUPS_KEY = "collapsedGroups"
    const val DRAFT_KEY_PREFIX = "draft:"
  }
}
