package com.dp.logcatapp.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PendingIntent.FLAG_IMMUTABLE
import android.app.PendingIntent.FLAG_UPDATE_CURRENT
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import com.dp.logcat.LogcatSession
import com.dp.logcat.LogcatUtil
import com.dp.logcatapp.R
import com.dp.logcatapp.ui.MainActivity
import com.dp.logcatapp.util.SettingsPrefKeys
import com.dp.logcatapp.util.getDefaultSharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class LogcatService : BaseService() {

  sealed interface LogcatSessionStatus {
    data class Started(val session: LogcatSession) : LogcatSessionStatus
    data object FailedToStart : LogcatSessionStatus

    val sessionOrNull: LogcatSession?
      get() = (this as? Started)?.session
  }

  private val _logcatSession = MutableStateFlow<LogcatSessionStatus?>(null)
  val logcatSessionStatus = _logcatSession.asStateFlow()

  private val restartTrigger = Channel<Unit>(capacity = 1, onBufferOverflow = DROP_OLDEST)

  private var mcpServer: McpLogServer? = null

  /** True while the MCP log server is listening. */
  val isMcpServerRunning: Boolean get() = mcpServer?.isRunning == true

  override fun onCreate() {
    super.onCreate()
    if (Build.VERSION.SDK_INT >= 26) {
      createNotificationChannel()
    }

    startMcpServer()

    lifecycleScope.launch {
      startNewLogcatSession()
      restartTrigger.consumeEach {
        val current = _logcatSession.getAndUpdate { null }
        current?.sessionOrNull?.let { session ->
          withContext(Dispatchers.Default) { session.stop() }
        }
        startNewLogcatSession()
      }
    }
  }

  fun restartLogcatSession() {
    restartTrigger.trySend(Unit)
  }

  private suspend fun startNewLogcatSession() {
    val logcatSession = newLogcatSession()
    if (logcatSession.start()) {
      _logcatSession.value = LogcatSessionStatus.Started(logcatSession)
      McpRuntime.setSession(active = true, paused = logcatSession.isPaused)
      mcpServer?.setLogcatSession(logcatSession)
    } else {
      _logcatSession.value = LogcatSessionStatus.FailedToStart
      McpRuntime.setSession(active = false, paused = false)
    }
  }

  private fun mcpPrefs(): Triple<Boolean, Int, Boolean> {
    val prefs = getDefaultSharedPreferences()
    return Triple(
      prefs.getBoolean(SettingsPrefKeys.Mcp.KEY_ENABLED, SettingsPrefKeys.Mcp.Default.ENABLED),
      prefs.getInt(SettingsPrefKeys.Mcp.KEY_PORT, SettingsPrefKeys.Mcp.Default.PORT),
      prefs.getBoolean(
        SettingsPrefKeys.Mcp.KEY_LAN_ACCESS,
        SettingsPrefKeys.Mcp.Default.LAN_ACCESS,
      ),
    )
  }

  private fun startMcpServer() {
    stopMcpServer()
    val (enabled, port, lanAccess) = mcpPrefs()
    val bindAddress =
      if (lanAccess) MCP_ALL_INTERFACES_ADDRESS else MCP_LOOPBACK_ADDRESS

    if (!enabled) {
      McpRuntime.setServer(
        enabled = false,
        running = false,
        port = port,
        bindAddress = bindAddress,
        lanAccess = lanAccess,
      )
      com.dp.logger.Logger.debug(LogcatService::class, "MCP server disabled in settings")
      // The keep-alive overlay is independent of the MCP server and still has to follow its pref.
      syncFloatingWindow()
      return
    }

    // A stale session collector may still be attached from a previous server instance.
    val server = McpLogServer(
      port = port,
      bindAddress = bindAddress,
      lanAccess = lanAccess,
      infoProvider = AndroidMcpInfoProvider(this),
    )
    val started = server.startServer()
    if (started) {
      // Attach the session that is already running, so enabling MCP from settings works
      // without waiting for the next logcat restart.
      server.setLogcatSession(_logcatSession.value?.sessionOrNull)
      mcpServer = server
      McpRuntime.recentLogsProvider = { limit -> server.recentLogLines(limit) }
      McpRuntime.setServer(
        enabled = true,
        running = true,
        port = port,
        bindAddress = bindAddress,
        lanAccess = lanAccess,
      )
      com.dp.logger.Logger.debug(
        LogcatService::class,
        "MCP server listening on $bindAddress:$port (LAN=$lanAccess)",
      )
    } else {
      server.stopServer()
      McpRuntime.setServer(
        enabled = true,
        running = false,
        port = port,
        bindAddress = bindAddress,
        lanAccess = lanAccess,
        error = server.startError ?: "failed to listen on port $port",
      )
      com.dp.logger.Logger.error(
        LogcatService::class,
        "MCP server failed to start on $bindAddress:$port: ${server.startError}",
      )
    }

    syncFloatingWindow()
  }

  /**
   * Starts or stops the invisible keep-alive overlay so it matches its preference.
   *
   * When the overlay permission is missing the device is asked to grant it with root first
   * (off the main thread, because `su` may wait for a prompt); only when that fails does the
   * preference get reset so nothing unfulfillable stays behind.
   */
  private fun syncFloatingWindow() {
    val prefs = getDefaultSharedPreferences()
    val floatingEnabled =
      prefs.getBoolean(
        SettingsPrefKeys.Mcp.KEY_FLOATING_WINDOW,
        SettingsPrefKeys.Mcp.Default.FLOATING_WINDOW,
      )
    if (!floatingEnabled) {
      FloatingWindowService.stop(this)
      return
    }
    if (android.provider.Settings.canDrawOverlays(this)) {
      FloatingWindowService.start(this)
      return
    }
    val context = this
    Thread {
      if (com.dp.logcatapp.util.ensureOverlayPermissionBlocking(context)) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
          FloatingWindowService.start(context)
        }
      } else {
        prefs.edit {
          putBoolean(SettingsPrefKeys.Mcp.KEY_FLOATING_WINDOW, false)
        }
      }
    }.start()
  }

  private fun stopMcpServer() {
    val server = mcpServer ?: return
    mcpServer = null
    McpRuntime.recentLogsProvider = null
    server.stopServer()
    val (enabled, port, lanAccess) = mcpPrefs()
    McpRuntime.setServer(
      enabled = enabled,
      running = false,
      port = port,
      bindAddress = if (lanAccess) MCP_ALL_INTERFACES_ADDRESS else MCP_LOOPBACK_ADDRESS,
      lanAccess = lanAccess,
    )
  }

  override fun onPreRegisterSharedPreferenceChangeListener() {
    val defaultBuffers = SettingsPrefKeys.Logcat.Default.BUFFERS
    if (defaultBuffers.isNotEmpty() && LogcatUtil.AVAILABLE_BUFFERS.isNotEmpty()) {
      val buffers = getDefaultSharedPreferences()
        .getStringSet(SettingsPrefKeys.Logcat.KEY_BUFFERS, emptySet())
      if (buffers.isNullOrEmpty()) {
        getDefaultSharedPreferences().edit {
          putStringSet(SettingsPrefKeys.Logcat.KEY_BUFFERS, defaultBuffers)
        }
      }
    }
  }

  override fun onStartCommand(
    intent: Intent?,
    flags: Int,
    startId: Int
  ): Int {
    super.onStartCommand(intent, flags, startId)
    startForeground(
      NOTIFICATION_ID,
      createNotification(_logcatSession.value?.sessionOrNull?.isRecording == true)
    )
    return START_STICKY
  }

  fun updateNotification(showStopRecording: Boolean) {
    val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    nm.notify(NOTIFICATION_ID, createNotification(showStopRecording))
  }

  private fun createNotification(addStopRecordingAction: Boolean): Notification {
    val startIntent = Intent(this, MainActivity::class.java)
    startIntent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    val contentIntent = PendingIntent.getActivity(
      this, 0, startIntent,
      FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE,
    )

    val exitIntent = Intent(this, MainActivity::class.java)
    exitIntent.putExtra(MainActivity.EXIT_EXTRA, true)
    exitIntent.action = "exit"
    val exitPendingIntent = PendingIntent.getActivity(
      this, 1, exitIntent,
      FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE
    )

    val builder = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL)
      .setSmallIcon(R.drawable.ic_perm_device_information_white_24dp)
      .setColor(ContextCompat.getColor(applicationContext, R.color.color_primary))
      .setContentTitle(getString(R.string.app_name))
      .setTicker(getString(R.string.app_name))
      .setContentText(getString(R.string.logcat_service))
      .setWhen(System.currentTimeMillis())
      .setContentIntent(contentIntent)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setAutoCancel(false)

    if (addStopRecordingAction) {
      val stopRecordingIntent = Intent(this, MainActivity::class.java)
      stopRecordingIntent.putExtra(MainActivity.STOP_RECORDING_EXTRA, true)
      stopRecordingIntent.action = "stop recording"
      val stopRecordingPendingIntent = PendingIntent.getActivity(
        this, 2,
        stopRecordingIntent,
        FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE
      )
      val stopRecordingAction = NotificationCompat.Action.Builder(
        R.drawable.ic_stop_white_24dp,
        getString(R.string.stop_recording), stopRecordingPendingIntent
      )
        .build()

      builder.addAction(stopRecordingAction)
    } else {
      val exitAction = NotificationCompat.Action.Builder(
        R.drawable.ic_clear_white_24dp,
        getString(R.string.exit), exitPendingIntent
      )
        .build()
      builder.addAction(exitAction)
    }

    builder.setLargeIcon(BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher))

    return builder.build()
  }

  @RequiresApi(26)
  private fun createNotificationChannel() {
    val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    val nc = NotificationChannel(
      NOTIFICATION_CHANNEL,
      getString(R.string.logcat_service_channel_name), NotificationManager.IMPORTANCE_LOW
    )
    nc.enableLights(false)
    nc.enableVibration(false)
    nm.createNotificationChannel(nc)
  }

  @RequiresApi(26)
  private fun deleteNotificationChannel() {
    val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    nm.deleteNotificationChannel(NOTIFICATION_CHANNEL)
  }

  override fun onDestroy() {
    super.onDestroy()
    stopMcpServer()
    FloatingWindowService.stop(this)
    McpRuntime.reset()
    _logcatSession.update { status ->
      status?.sessionOrNull?.stop()
      null
    }

    if (Build.VERSION.SDK_INT >= 26) {
      deleteNotificationChannel()
    }
  }

  override fun onSharedPreferenceChanged(
    sharedPreferences: SharedPreferences,
    key: String?
  ) {
    super.onSharedPreferenceChanged(sharedPreferences, key)
    when (key) {
      SettingsPrefKeys.Logcat.KEY_POLL_INTERVAL -> {
        val pollInterval = sharedPreferences.getInt(
          key,
          SettingsPrefKeys.Logcat.Default.POLL_INTERVAL
        )
        _logcatSession.value?.sessionOrNull?.apply { pollIntervalMs = pollInterval.toLong() }
      }
      SettingsPrefKeys.Logcat.KEY_BUFFERS,
      SettingsPrefKeys.Logcat.KEY_MAX_LOGS -> {
        restartTrigger.trySend(Unit)
      }
      SettingsPrefKeys.Mcp.KEY_ENABLED,
      SettingsPrefKeys.Mcp.KEY_PORT,
      SettingsPrefKeys.Mcp.KEY_LAN_ACCESS -> {
        val enabled = sharedPreferences.getBoolean(
          SettingsPrefKeys.Mcp.KEY_ENABLED,
          SettingsPrefKeys.Mcp.Default.ENABLED
        )
        if (enabled) {
          // startMcpServer() stops the previous instance first, so one branch covers
          // enable, port changes and bind-mode changes.
          startMcpServer()
        } else {
          stopMcpServer()
          syncFloatingWindow()
        }
      }
      SettingsPrefKeys.Mcp.KEY_FLOATING_WINDOW -> syncFloatingWindow()
    }
  }

  private fun newLogcatSession(): LogcatSession {
    val sharedPreferences = getDefaultSharedPreferences()
    val bufferValues = sharedPreferences.getStringSet(
      SettingsPrefKeys.Logcat.KEY_BUFFERS,
      SettingsPrefKeys.Logcat.Default.BUFFERS
    )!!
    val pollInterval = sharedPreferences.getInt(
      SettingsPrefKeys.Logcat.KEY_POLL_INTERVAL,
      SettingsPrefKeys.Logcat.Default.POLL_INTERVAL
    )
    val maxLogs = sharedPreferences.getInt(
      SettingsPrefKeys.Logcat.KEY_MAX_LOGS,
      SettingsPrefKeys.Logcat.Default.MAX_LOGS
    )

    val buffers = LogcatUtil.AVAILABLE_BUFFERS
    val logcatBuffers = bufferValues.mapNotNull { e ->
      buffers.getOrNull(e.toInt())
        ?.lowercase(Locale.getDefault())
    }.toSet().ifEmpty {
      sharedPreferences.edit {
        putStringSet(
          SettingsPrefKeys.Logcat.KEY_BUFFERS,
          SettingsPrefKeys.Logcat.Default.BUFFERS
        )
      }
      LogcatUtil.DEFAULT_BUFFERS
    }

    return LogcatSession(
      capacity = maxLogs,
      buffers = logcatBuffers,
      pollIntervalMs = pollInterval.toLong()
    )
  }

  companion object {
    private const val NOTIFICATION_CHANNEL = "logcat_channel_01"
    private const val NOTIFICATION_ID = 1

    fun getMcpServerPort(context: Context): Int {
      return try {
        val prefs = context.getDefaultSharedPreferences()
        prefs.getInt(
          SettingsPrefKeys.Mcp.KEY_PORT,
          SettingsPrefKeys.Mcp.Default.PORT
        )
      } catch (e: Exception) {
        SettingsPrefKeys.Mcp.Default.PORT
      }
    }

    fun isMcpServerEnabled(context: Context): Boolean {
      return try {
        val prefs = context.getDefaultSharedPreferences()
        prefs.getBoolean(
          SettingsPrefKeys.Mcp.KEY_ENABLED,
          SettingsPrefKeys.Mcp.Default.ENABLED
        )
      } catch (e: Exception) {
        false
      }
    }

    fun start(context: Context) {
      val intent = Intent(context, LogcatService::class.java)
      ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
      val intent = Intent(context, LogcatService::class.java)
      context.stopService(intent)
    }
  }
}