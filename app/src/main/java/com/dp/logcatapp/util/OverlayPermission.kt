package com.dp.logcatapp.util

import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Returns true when this app is allowed to draw overlays.
 *
 * When the permission is missing the device is asked to grant it through `appops` with root, so
 * the "Display over other apps" screen does not have to be opened (and accepted) every time.
 * Returns false when the permission is still missing, in which case the caller should send the
 * user to the system settings screen instead.
 */
suspend fun ensureOverlayPermission(context: Context): Boolean =
  withContext(Dispatchers.IO) { ensureOverlayPermissionBlocking(context) }

/**
 * Blocking variant of [ensureOverlayPermission].
 *
 * Never call this on the main thread: spawning `su` waits for the root prompt.
 */
fun ensureOverlayPermissionBlocking(context: Context): Boolean {
  if (Settings.canDrawOverlays(context)) return true
  if (!hasRoot()) return false
  return try {
    val process = Runtime.getRuntime().exec(
      arrayOf("su", "-c", "appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
    )
    process.waitFor()
    Settings.canDrawOverlays(context)
  } catch (t: Throwable) {
    false
  }
}

private fun hasRoot(): Boolean = try {
  val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
  val exited = process.waitFor() == 0
  process.destroy()
  exited
} catch (t: Throwable) {
  false
}
