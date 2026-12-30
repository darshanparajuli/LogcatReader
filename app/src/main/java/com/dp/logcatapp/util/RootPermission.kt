package com.dp.logcatapp.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Grants [Manifest.permission.READ_LOGS] and accepts the system "allow access to all device logs"
 * prompt through a root shell, so the prompt does not have to be confirmed by hand after every
 * install (Android 16+ asks for log access once per installation).
 */
object RootPermission {

  const val READ_LOGS = Manifest.permission.READ_LOGS

  /** Set once the root bootstrap has run, so the shell script is not executed on every launch. */
  private const val PREF_LOG_ACCESS_HANDLED = "log_access_prompt_handled"

  fun isReadLogsGranted(context: Context): Boolean = ContextCompat.checkSelfPermission(
    context,
    READ_LOGS,
  ) == PackageManager.PERMISSION_GRANTED

  fun hasRoot(): Boolean = try {
    val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
    val exited = process.waitFor() == 0
    process.destroy()
    exited
  } catch (t: Throwable) {
    false
  }

  /**
   * The shell commands that grant log access. `pm grant` covers the permission, the appop makes
   * ROMs that gate log access behind an appop accept it as well.
   */
  fun buildGrantCommand(packageName: String): String =
    "pm grant $packageName $READ_LOGS; appops set $packageName READ_LOGS allow"

  /** Blocking on purpose: called from a worker thread. */
  fun grantReadLogsBlocking(context: Context): Boolean {
    if (!hasRoot()) return false
    return try {
      val process = Runtime.getRuntime().exec(
        arrayOf("su", "-c", buildGrantCommand(context.packageName))
      )
      process.waitFor()
      process.destroy()
      isReadLogsGranted(context)
    } catch (t: Throwable) {
      false
    }
  }

  /**
   * Runs the root bootstrap once per installation: grant the permission, then wait for the system
   * log-access dialog and accept it ("allow once") if it shows up anyway.
   */
  fun bootstrapLogAccess(context: Context) {
    val prefs = context.getDefaultSharedPreferences()
    if (prefs.getBoolean(PREF_LOG_ACCESS_HANDLED, false)) return
    if (!hasRoot()) return
    Thread {
      val granted = grantReadLogsBlocking(context)
      val accepted = autoAcceptLogAccessDialogBlocking(context)
      // Remember the success only; a failed attempt stays pending so a later launch with root
      // (the root manager may need a one-time approval) tries again.
      if (granted || accepted) {
        prefs.edit().putBoolean(PREF_LOG_ACCESS_HANDLED, true).apply()
      }
    }.start()
  }

  /**
   * Waits up to [timeoutSteps] seconds for the system "allow access to all device logs" prompt and
   * taps its "allow once" button. Returns true when a button was tapped.
   */
  fun autoAcceptLogAccessDialogBlocking(
    context: Context,
    timeoutSteps: Int = 8,
  ): Boolean {
    val script = File(context.cacheDir, "lr_accept_log_access.sh")
    return try {
      script.writeText(acceptScript(timeoutSteps))
      val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "sh ${script.absolutePath}"))
      val output = process.inputStream.bufferedReader().use { it.readText() }
      process.waitFor()
      process.destroy()
      output.contains(TAPPED_MARKER)
    } catch (t: Throwable) {
      false
    } finally {
      script.delete()
    }
  }

  private const val TAPPED_MARKER = "TAPPED"

  private fun acceptScript(timeoutSteps: Int): String = """
    |UI=/data/local/tmp/lr_ui.xml
    |i=0
    |while [ ${'$'}i -lt $timeoutSteps ]; do
    |  rm -f ${'$'}UI
    |  uiautomator dump ${'$'}UI >/dev/null 2>&1
    |  if [ -f ${'$'}UI ]; then
    |    for t in '允许访问一次' 'Allow once' '允許訪問一次' '允許存取一次' 'Permit once'; do
    |      node=${'$'}(grep -o "text=\"${'$'}t\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" ${'$'}UI | head -n 1)
    |      if [ -n "${'$'}node" ]; then
    |        b=${'$'}(printf '%s' "${'$'}node" | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/')
    |        set -- ${'$'}b
    |        input tap ${'$'}(( (${'$'}1+${'$'}3)/2 )) ${'$'}(( (${'$'}2+${'$'}4)/2 ))
    |        echo "$TAPPED_MARKER ${'$'}t"
    |        rm -f ${'$'}UI
    |        exit 0
    |      fi
    |    done
    |  fi
    |  sleep 1
    |  i=${'$'}((i+1))
    |done
    |rm -f ${'$'}UI
    |exit 2
  """.trimMargin()
}
