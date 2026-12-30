package com.dp.logcatapp.services

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Loopback address the MCP server listens on by default. */
const val MCP_LOOPBACK_ADDRESS = "127.0.0.1"

/** Wildcard address used when the user allows connections from the local network. */
const val MCP_ALL_INTERFACES_ADDRESS = "0.0.0.0"

/**
 * Immutable snapshot of the MCP server runtime.
 *
 * The foreground [LogcatService], the settings screen and the floating window all observe this
 * through [McpRuntime.state], so none of them has to poll the server over HTTP to find out
 * whether it is up, on which port, or how many logs it has captured.
 */
data class McpServerState(
  val enabled: Boolean = false,
  val running: Boolean = false,
  val port: Int = McpLogServer.DEFAULT_PORT,
  val bindAddress: String = MCP_LOOPBACK_ADDRESS,
  val lanAccess: Boolean = false,
  val error: String? = null,
  val logCount: Int = 0,
  val errorCount: Int = 0,
  val lastLog: String? = null,
  val sessionActive: Boolean = false,
  val sessionPaused: Boolean = false,
  val sseClients: Int = 0,
) {
  val loopbackBaseUrl: String get() = "http://$MCP_LOOPBACK_ADDRESS:$port"

  val loopbackMcpUrl: String get() = "$loopbackBaseUrl/mcp"

  val webUiUrl: String get() = "$loopbackBaseUrl/"

  /** True when something is listening and MCP is turned on in settings. */
  val available: Boolean get() = enabled && running
}

/**
 * Process-wide holder for [McpServerState] plus the small helpers that mutate it.
 *
 * It deliberately has no Android dependencies so the MCP protocol can be unit tested on the JVM.
 */
object McpRuntime {
  private val _state = MutableStateFlow(McpServerState())

  val state: StateFlow<McpServerState> = _state.asStateFlow()

  /**
   * Supplies the newest log lines for the expanded floating window.
   *
   * Set while a logcat session buffers logs and cleared when the server stops, so the overlay never
   * holds on to a stale buffer. Android-free on purpose: unit tests can stub it.
   */
  @Volatile
  var recentLogsProvider: ((Int) -> List<String>)? = null

  fun setServer(
    enabled: Boolean,
    running: Boolean,
    port: Int,
    bindAddress: String,
    lanAccess: Boolean,
    error: String? = null,
  ) {
    _state.update {
      it.copy(
        enabled = enabled,
        running = running,
        port = port,
        bindAddress = bindAddress,
        lanAccess = lanAccess,
        error = error,
        // A stopped server has no buffered logs to report anymore.
        logCount = if (running) it.logCount else 0,
        errorCount = if (running) it.errorCount else 0,
        lastLog = if (running) it.lastLog else null,
        sseClients = if (running) it.sseClients else 0,
      )
    }
  }

  fun setSession(active: Boolean, paused: Boolean) {
    _state.update { it.copy(sessionActive = active, sessionPaused = paused) }
  }

  fun setLogStats(count: Int, errors: Int, lastLog: String?) {
    _state.update {
      it.copy(logCount = count, errorCount = errors, lastLog = lastLog ?: it.lastLog)
    }
  }

  fun setSseClients(count: Int) {
    _state.update { it.copy(sseClients = count) }
  }

  fun reset() {
    _state.value = McpServerState()
  }
}
