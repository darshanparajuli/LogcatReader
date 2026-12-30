package com.dp.logcatapp.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.dp.logcatapp.R
import com.dp.logcatapp.ui.MainActivity

/**
 * Floating window with two modes.
 *
 * Collapsed (default): a completely transparent single pixel that keeps the process alive in the
 * background. Expanded: a draggable panel showing live logs, opened from the notification action
 * or [ACTION_EXPAND] and collapsed again with its own button.
 */
class FloatingWindowService : Service() {

  private val windowManager by lazy {
    getSystemService(Context.WINDOW_SERVICE) as WindowManager
  }
  private val handler = Handler(Looper.getMainLooper())

  private var rootView: View? = null
  private var layoutParams: WindowManager.LayoutParams? = null
  private var logView: TextView? = null
  private var footer: TextView? = null
  private var expanded = false

  private val refreshLogs = object : Runnable {
    override fun run() {
      if (!expanded) return
      val textView = logView
      if (textView != null) {
        val lines = McpRuntime.recentLogsProvider?.invoke(LOG_LINES).orEmpty()
        textView.text = if (lines.isEmpty()) {
          getString(R.string.floating_window_logs_empty)
        } else {
          lines.joinToString("\n")
        }
        (textView.parent as? ScrollView)?.post {
          (textView.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN)
        }
      }
      footer?.text = logCounters()
      handler.postDelayed(this, REFRESH_INTERVAL_MS)
    }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      createNotificationChannel()
    }
    startForeground(NOTIFICATION_ID, buildNotification())
    updateOverlay()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_EXPAND -> setExpanded(true)
      ACTION_COLLAPSE -> setExpanded(false)
      else -> if (rootView == null) updateOverlay()
    }
    return START_STICKY
  }

  override fun onDestroy() {
    handler.removeCallbacksAndMessages(null)
    removeOverlay()
    super.onDestroy()
  }

  private fun setExpanded(value: Boolean) {
    if (expanded == value) return
    expanded = value
    updateOverlay()
    startForeground(NOTIFICATION_ID, buildNotification())
  }

  /** (Re)creates the window for the current [expanded] mode. */
  private fun updateOverlay() {
    removeOverlay()
    if (!Settings.canDrawOverlays(this)) {
      // Without the permission there is no point in keeping the service around.
      stopSelf()
      return
    }
    val view = if (expanded) buildExpandedView() else View(this).apply {
      setBackgroundColor(Color.TRANSPARENT)
    }
    val params = buildLayoutParams(expanded)
    try {
      windowManager.addView(view, params)
      rootView = view
      layoutParams = params
    } catch (t: Throwable) {
      // Some OEM builds refuse overlay windows even with the permission: the foreground
      // notification alone still keeps the service (and the logcat session) alive.
      com.dp.logger.Logger.debug(FloatingWindowService::class, "overlay add failed: $t")
      stopSelf()
      return
    }
    handler.removeCallbacks(refreshLogs)
    if (expanded) {
      handler.post(refreshLogs)
    }
  }

  private fun removeOverlay() {
    handler.removeCallbacks(refreshLogs)
    logView = null
    footer = null
    val view = rootView ?: return
    rootView = null
    layoutParams = null
    try {
      windowManager.removeView(view)
    } catch (t: Throwable) {
      com.dp.logger.Logger.debug(FloatingWindowService::class, "overlay remove failed: $t")
    }
  }

  private fun buildLayoutParams(expanded: Boolean): WindowManager.LayoutParams {
    val metrics = resources.displayMetrics
    return if (expanded) {
      WindowManager.LayoutParams(
        (metrics.widthPixels * EXPANDED_WIDTH_FRACTION).toInt(),
        (metrics.heightPixels * EXPANDED_HEIGHT_FRACTION).toInt(),
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
          WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = dp(8)
        y = (metrics.heightPixels * 0.14f).toInt()
      }
    } else {
      WindowManager.LayoutParams(
        OVERLAY_SIZE,
        OVERLAY_SIZE,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
      }
    }
  }

  private fun buildExpandedView(): View {
    val title = TextView(this).apply {
      text = getString(R.string.floating_window_logs_title)
      setTextColor(Color.WHITE)
      textSize = 14f
      typeface = Typeface.DEFAULT_BOLD
    }
    val dragHandle = TextView(this).apply {
      text = "≡"
      setTextColor(Color.WHITE)
      textSize = 18f
      gravity = Gravity.CENTER
      setPadding(dp(8), 0, dp(10), 0)
      setOnTouchListener(dragTouchListener())
    }
    val collapse = TextView(this).apply {
      text = getString(R.string.floating_window_collapse)
      setTextColor(Color.parseColor("#B3E5FC"))
      textSize = 13f
      setPadding(dp(12), dp(6), dp(12), dp(6))
      background = roundedBackground(Color.parseColor("#33FFFFFF"), dp(14))
      setOnClickListener { setExpanded(false) }
    }
    footer = TextView(this).apply {
      setTextColor(Color.parseColor("#99FFFFFF"))
      textSize = 10f
      text = logCounters()
    }
    val header = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      addView(dragHandle)
      addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
      addView(collapse)
    }
    val log = TextView(this).apply {
      setTextColor(Color.parseColor("#E6FFFFFF"))
      textSize = 9f
      typeface = Typeface.MONOSPACE
      setLineSpacing(0f, 1.15f)
      setTextIsSelectable(true)
    }
    logView = log
    val scroll = ScrollView(this).apply {
      isVerticalScrollBarEnabled = true
      addView(
        log,
        LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT,
          LinearLayout.LayoutParams.WRAP_CONTENT,
        ),
      )
    }
    return LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(12), dp(10), dp(12), dp(10))
      background = roundedBackground(Color.parseColor("#F01A1C22"), dp(14))
      addView(header, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
      addView(
        scroll,
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
          topMargin = dp(8)
        },
      )
      addView(
        footer,
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
          topMargin = dp(6)
        },
      )
    }
  }

  private fun logCounters(): String {
    val state = McpRuntime.state.value
    return getString(
      R.string.floating_window_log_counters,
      state.logCount,
      state.errorCount,
    )
  }

  private fun dragTouchListener(): View.OnTouchListener {
    var startX = 0
    var startY = 0
    var touchX = 0f
    var touchY = 0f
    return View.OnTouchListener { _, event ->
      val params = layoutParams ?: return@OnTouchListener false
      when (event.action) {
        MotionEvent.ACTION_DOWN -> {
          startX = params.x
          startY = params.y
          touchX = event.rawX
          touchY = event.rawY
          true
        }
        MotionEvent.ACTION_MOVE -> {
          params.x = startX + (event.rawX - touchX).toInt()
          params.y = startY + (event.rawY - touchY).toInt()
          runCatching { windowManager.updateViewLayout(rootView, params) }
          true
        }
        else -> false
      }
    }
  }

  private fun roundedBackground(color: Int, radius: Int): GradientDrawable =
    GradientDrawable().apply {
      setColor(color)
      cornerRadius = radius.toFloat()
    }

  private fun dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()

  private fun buildNotification(): Notification {
    val contentIntent = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val toggleIntent = PendingIntent.getService(
      this,
      1,
      Intent(this, FloatingWindowService::class.java).apply {
        action = if (expanded) ACTION_COLLAPSE else ACTION_EXPAND
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL)
      .setSmallIcon(R.drawable.ic_perm_device_information_white_24dp)
      .setColor(ContextCompat.getColor(applicationContext, R.color.color_primary))
      .setContentTitle(getString(R.string.app_name))
      .setContentText(
        getString(
          if (expanded) {
            R.string.floating_window_expanded_notification_text
          } else {
            R.string.floating_window_keepalive_notification_text
          },
        ),
      )
      .setContentIntent(contentIntent)
      .addAction(
        0,
        getString(
          if (expanded) {
            R.string.floating_window_collapse
          } else {
            R.string.floating_window_show_logs_action
          },
        ),
        toggleIntent,
      )
      .setPriority(NotificationCompat.PRIORITY_MIN)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setOngoing(true)
      .setShowWhen(false)
      .setAutoCancel(false)
      .build()
  }

  @RequiresApi(26)
  private fun createNotificationChannel() {
    val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    val channel = NotificationChannel(
      NOTIFICATION_CHANNEL,
      getString(R.string.floating_window_channel_name),
      NotificationManager.IMPORTANCE_MIN,
    ).apply {
      description = getString(R.string.floating_window_channel_desc)
      setShowBadge(false)
    }
    nm.createNotificationChannel(channel)
  }

  companion object {
    const val NOTIFICATION_ID = 2
    const val NOTIFICATION_CHANNEL = "floating_window_channel"

    const val ACTION_EXPAND = "com.dp.logcatapp.action.EXPAND_FLOATING_LOGS"
    const val ACTION_COLLAPSE = "com.dp.logcatapp.action.COLLAPSE_FLOATING_LOGS"

    /** A single pixel is enough for the collapsed keep-alive window. */
    private const val OVERLAY_SIZE = 1

    private const val EXPANDED_WIDTH_FRACTION = 0.95f
    private const val EXPANDED_HEIGHT_FRACTION = 0.62f

    private const val LOG_LINES = 120
    private const val REFRESH_INTERVAL_MS = 700L

    private const val ACTION_STOP = "stop"

    @Volatile
    @JvmStatic
    var isRunning: Boolean = false
      private set

    fun start(context: Context) {
      ContextCompat.startForegroundService(
        context,
        Intent(context, FloatingWindowService::class.java),
      )
      isRunning = true
    }

    /** Expands the overlay into the log panel (used by settings and tests). */
    fun showLogs(context: Context) {
      isRunning = true
      ContextCompat.startForegroundService(
        context,
        Intent(context, FloatingWindowService::class.java).apply { action = ACTION_EXPAND },
      )
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, FloatingWindowService::class.java))
      isRunning = false
    }
  }
}
