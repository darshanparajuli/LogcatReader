package com.dp.logcatapp.services

import com.dp.logcat.Log
import com.dp.logcat.LogPriority
import com.dp.logcat.LogcatSession
import com.dp.logger.Logger
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * MCP (Model Context Protocol) server that exposes LogcatReader's log stream to AI tools.
 *
 * Transport: MCP "streamable HTTP" on `POST /mcp` (JSON-RPC 2.0, single requests and batches),
 * plus a `GET /mcp` server-sent-events stream used by the bundled web UI, `DELETE /mcp` for
 * session termination, `GET /health` for status and `GET /` for a browser log viewer.
 *
 * By default the server binds to [MCP_LOOPBACK_ADDRESS] so that only this device (and a host
 * machine using `adb forward tcp:<port> tcp:<port>`) can reach it. Binding to
 * [MCP_ALL_INTERFACES_ADDRESS] is opt-in through settings.
 *
 * Tools: get_logs, search_logs, get_log_stats, get_session_status, clear_logs, wait_for_logs,
 * get_device_info, get_packages. Resources: logcat://status, logcat://logs/recent.
 */
class McpLogServer(
  private val port: Int = DEFAULT_PORT,
  private val bindAddress: String = MCP_LOOPBACK_ADDRESS,
  private val lanAccess: Boolean = bindAddress != MCP_LOOPBACK_ADDRESS,
  private val infoProvider: McpInfoProvider = McpInfoProvider.None,
) : NanoHTTPD(bindAddress, port) {

  companion object {
    const val DEFAULT_PORT = 8765
    private const val TAG = "McpLogServer"

    /** Protocol-visible server name reported in `serverInfo.name`. */
    internal const val SERVER_NAME = "logcatreader"
    private const val SERVER_TITLE = "LogcatReader MCP Server"
    const val SERVER_VERSION = "2.0.0"

    /** Newest protocol revision this server speaks. */
    const val LATEST_PROTOCOL_VERSION = "2025-06-18"

    /** Revisions echoed back when a client asks for one of them. */
    private val SUPPORTED_PROTOCOL_VERSIONS =
      listOf("2024-11-05", "2025-03-26", "2025-06-18")

    private const val MAX_BUFFER_SIZE = 10_000
    private const val MAX_SSE_CLIENTS = 8
    private const val MAX_BATCH_SIZE = 32
    private const val SSE_KEEPALIVE_MS = 15_000L
    private const val SSE_MAX_LIFETIME_MS = 10 * 60 * 1000L

    private val PRIORITY_ORDER = listOf(
      LogPriority.VERBOSE,
      LogPriority.DEBUG,
      LogPriority.INFO,
      LogPriority.WARNING,
      LogPriority.ERROR,
      LogPriority.ASSERT,
      LogPriority.FATAL,
    )

    private const val JSON_MIME = "application/json; charset=utf-8"

    private const val SSE_CLOSE_EVENT = "__close__"

    private val SSE_KEEPALIVE_BYTES = ":\n\n".toByteArray(Charsets.UTF_8)

    private const val INSTRUCTIONS = """
LogcatReader exposes this Android device's logcat buffers over MCP.

Endpoint: http://127.0.0.1:%PORT%/mcp (from this device), and the same port after
`adb forward tcp:%PORT% tcp:%PORT% (from a computer).
Open http://127.0.0.1:%PORT%/ in a browser for a live log viewer.

Guidance:
- get_logs reads the buffered logs. Pass `format: "json"` for machine-readable entries.
- Pass the returned `latest_seq` back as `since_seq` to read only newer logs.
- wait_for_logs long-polls for new logs; combine it with `since_seq` to tail in real time.
- search_logs supports `regex: true`; get_log_stats summarises priority/tag counts.
- Filter by application with `package` (see get_packages for installed package names).
- Logs are only buffered while the LogcatReader log session is running.
"""

    private const val LOCAL_UI_HTML = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>LogcatReader MCP</title>
<style>
*{box-sizing:border-box;margin:0;padding:0}
body{font:13px/1.4 -apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,monospace;background:#12121f;color:#e3e3ea;height:100vh;display:flex;flex-direction:column}
header{display:flex;gap:10px;align-items:center;flex-wrap:wrap;padding:8px 14px;background:#1b1b2e;border-bottom:1px solid #2c2c47}
.brand{font-weight:700;color:#e94560}
.controls{display:flex;gap:6px;align-items:center;flex-wrap:wrap}
select,input{background:#242440;color:#e3e3ea;border:1px solid #33335a;border-radius:5px;padding:4px 7px;font-size:12px}
input{width:120px}
button{background:#e94560;color:#fff;border:0;border-radius:5px;padding:5px 10px;font-size:12px;cursor:pointer}
button.ghost{background:#2c2c47}
#stat{margin-left:auto;font-size:11px;color:#9aa0b5}
main{flex:1;overflow:auto}
table{width:100%;border-collapse:collapse}
th{position:sticky;top:0;background:#1b1b2e;color:#9aa0b5;font-size:11px;text-align:left;padding:5px 8px;border-bottom:1px solid #2c2c47}
td{padding:2px 8px;border-bottom:1px solid #1c1c30;vertical-align:top}
tr:hover{background:#1b1b2e}
.time{color:#8a8fa3;white-space:nowrap}
.pid{color:#8a8fa3}
.level{font-weight:700;text-align:center;width:24px}
.tag{color:#f0a500;max-width:190px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.msg{word-break:break-word;white-space:pre-wrap}
.V{color:#9aa0b5}.D{color:#4fc3f7}.I{color:#81c784}.W{color:#ffb74d}.E{color:#e57373}.F{color:#ef5350}.A{color:#ef5350}
</style>
</head>
<body>
<header>
  <div class="brand">LogcatReader</div>
  <div class="controls">
    <select id="level"><option value="">ALL</option><option>V</option><option>D</option><option>I</option><option>W</option><option>E</option><option>F</option></select>
    <input id="tag" placeholder="tag"/>
    <input id="kw" placeholder="keyword"/>
    <button id="btn-pause" class="ghost">Pause</button>
    <button id="btn-clear" class="ghost">Clear</button>
    <button id="btn-copy" class="ghost">Copy MCP URL</button>
  </div>
  <div id="stat">connecting…</div>
</header>
<main><table><thead><tr><th>Time</th><th>PID</th><th>Lvl</th><th>Tag</th><th>Message</th></tr></thead><tbody id="rows"></tbody></table></main>
<script>
var rows=document.getElementById('rows'),stat=document.getElementById('stat'),main=document.querySelector('main');
var paused=false,shown=0,es=null,MAX_ROWS=2000;
document.getElementById('btn-copy').onclick=function(){
  var url=location.origin+'/mcp';
  if(navigator.clipboard&&navigator.clipboard.writeText){navigator.clipboard.writeText(url);stat.textContent='copied '+url;}
  else{window.prompt('MCP endpoint',url);}
};
document.getElementById('btn-pause').onclick=function(){paused=!paused;this.textContent=paused?'Resume':'Pause';};
document.getElementById('btn-clear').onclick=function(){rows.textContent='';shown=0;stat.textContent='cleared';};
function want(l){
  var lv=document.getElementById('level').value,t=document.getElementById('tag').value.toLowerCase(),k=document.getElementById('kw').value.toLowerCase();
  if(lv&&l.level!==lv)return false;
  if(t&&(l.tag||'').toLowerCase().indexOf(t)<0)return false;
  if(k&&(l.message||'').toLowerCase().indexOf(k)<0)return false;
  return true;
}
function add(l){
  if(!want(l))return;
  var tr=document.createElement('tr');
  function cell(cls,text){var td=document.createElement('td');td.className=cls;td.textContent=text;tr.appendChild(td);}
  cell('time',(l.date||'')+' '+(l.time||''));
  cell('pid',l.pid||'');
  cell('level '+l.level,l.level||'');
  cell('tag',l.tag||'');
  cell('msg',l.message||'');
  rows.appendChild(tr);shown++;
  while(rows.childElementCount>MAX_ROWS){rows.removeChild(rows.firstElementChild);}
  if(!paused){main.scrollTop=main.scrollHeight;}
}
function addAll(list){if(!list)return;for(var i=0;i<list.length;i++)add(list[i]);}
function load(){
  fetch('/mcp',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({jsonrpc:'2.0',id:1,method:'tools/call',params:{name:'get_logs',arguments:{limit:300,format:'json'}}})})
    .then(function(r){return r.json();})
    .then(function(d){
      try{
        var text=d.result.content[0].text;var obj=JSON.parse(text);addAll(obj.logs);
        stat.textContent=(obj.meta.buffered||0)+' buffered · '+(obj.meta.errors||0)+' errors · live';
      }catch(e){stat.textContent='connected (no logs yet)';}
    })
    .catch(function(){stat.textContent='load failed - retrying';setTimeout(load,2000);});
}
function connect(){
  es=new EventSource('/mcp');
  es.onopen=function(){stat.textContent='live';};
  es.onerror=function(){stat.textContent='reconnecting…';es.close();setTimeout(connect,2000);};
  es.addEventListener('logs',function(e){try{addAll(JSON.parse(e.data));}catch(x){}});
}
load();connect();
</script>
</body></html>"""
  }

  /** A buffered log paired with a server-lifetime monotonic sequence number. */
  private data class BufferedLog(val seq: Long, val log: Log)

  private val scopeLock = Any()
  private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @Volatile
  private var logcatSession: LogcatSession? = null

  private val bufferLock = Any()
  private val logBuffer = ArrayDeque<BufferedLog>()
  private var errorLogCount = 0

  // Seed from wall-clock time so sequence numbers stay monotonic even if the MCP server is
  // toggled off and on again, keeping a client's previously saved cursor valid.
  private val nextLogSeq = AtomicLong(System.currentTimeMillis())

  /** Signalled whenever new logs are appended, so wait_for_logs can long-poll. */
  private val newLogSignal = Channel<Unit>(Channel.CONFLATED)

  // SSE subscribers (web UI / optional MCP GET stream).
  private val sseClients = ConcurrentLinkedQueue<SseClient>()

  private var logCollectionJob: Job? = null
  private var statusJob: Job? = null
  private var sseJanitorJob: Job? = null

  private val startedAt = AtomicLong(0L)
  private val requestCount = AtomicLong(0L)

  @Volatile
  private var running = false

  @Volatile
  private var lastStartError: String? = null

  /** True while the HTTP listener is up. */
  val isRunning: Boolean get() = running

  /** Human readable reason for the last failed start, or null. */
  val startError: String? get() = lastStartError

  fun setLogcatSession(session: LogcatSession?) {
    // Always drop the previous collector first: when the session is cleared (MCP disabled)
    // the old job would otherwise keep appending logs from a session nobody is reading.
    logCollectionJob?.cancel()
    logCollectionJob = null
    logcatSession = session
    synchronized(bufferLock) {
      logBuffer.clear()
      errorLogCount = 0
    }
    McpRuntime.setSession(
      active = session?.isActive ?: false,
      paused = session?.isPaused ?: false,
    )
    McpRuntime.setLogStats(0, 0, null)
    if (session != null) {
      startLogCollection(session)
    }
  }

  private fun startLogCollection(session: LogcatSession) {
    logCollectionJob = scope.launch {
      while (isActive) {
        try {
          // Collect the unfiltered stream: filters/exclusions set in the log UI must not hide
          // logs from AI tools.
          session.unfilteredLogs.collect { logs ->
            appendLogs(logs)
            notifySseSubscribers(logs)
            // Wake any wait_for_logs long-poll.
            newLogSignal.trySend(Unit)
          }
        } catch (e: Exception) {
          Logger.error(TAG, "Error collecting logs, retrying in 2s", e)
        }
        // The flow ended: either the session stopped or it ended unexpectedly.
        // Exit only when the session is no longer active, otherwise re-subscribe.
        if (!session.isActive) break
        delay(2000)
      }
    }
  }

  private fun appendLogs(logs: List<Log>) {
    if (logs.isEmpty()) return
    synchronized(bufferLock) {
      for (log in logs) {
        logBuffer.addLast(BufferedLog(nextLogSeq.incrementAndGet(), log))
        if (isErrorPriority(log.priority)) {
          errorLogCount++
        }
      }
      while (logBuffer.size > MAX_BUFFER_SIZE) {
        val removed = logBuffer.removeFirst()
        if (isErrorPriority(removed.log.priority)) {
          errorLogCount--
        }
      }
    }
  }

  private fun snapshot(): List<BufferedLog> = synchronized(bufferLock) { logBuffer.toList() }

  private fun bufferedErrorCount(): Int = synchronized(bufferLock) { errorLogCount }

  private fun latestSeq(): Long = synchronized(bufferLock) { logBuffer.lastOrNull()?.seq ?: 0L }

  private fun isErrorPriority(priority: LogPriority): Boolean =
    priority == LogPriority.ERROR || priority == LogPriority.ASSERT || priority == LogPriority.FATAL

  private fun notifySseSubscribers(logs: List<Log>) {
    if (sseClients.isEmpty()) return
    val event = buildSseEvent("logs", logsToJson(logs))
    for (client in sseClients) {
      client.offer(event)
    }
  }

  private fun buildSseEvent(event: String, data: String): String = "event: $event\ndata: $data\n\n"

  // region HTTP routing

  override fun serve(session: IHTTPSession): Response {
    requestCount.incrementAndGet()
    val uri = session.uri
    return when {
      session.method == Method.OPTIONS -> cors(noContent())
      uri == "/" || uri == "/index.html" -> cors(
        newFixedLengthResponse(Status.OK, "text/html; charset=utf-8", LOCAL_UI_HTML)
      )
      uri == "/health" -> cors(jsonResponse(Status.OK, healthPayload()))
      uri == "/logs" -> cors(
        newFixedLengthResponse(Status.OK, "text/plain; charset=utf-8", recentLogsText(500))
      )
      uri == "/mcp" -> when (session.method) {
        Method.POST -> handleMcpPost(session)
        Method.GET -> handleMcpSse()
        Method.DELETE -> cors(noContent())
        else -> cors(
          jsonResponse(
            Status.METHOD_NOT_ALLOWED,
            JSONObject().put("error", "Method ${session.method} not supported on /mcp"),
          )
        )
      }
      else -> cors(
        newFixedLengthResponse(
          Status.NOT_FOUND,
          JSON_MIME,
          JSONObject()
            .put("error", "Not found: $uri")
            .put("hint", "POST /mcp for MCP JSON-RPC, GET /mcp for the SSE stream, GET /health for status")
            .toString(),
        )
      )
    }
  }

  private fun handleMcpPost(session: IHTTPSession): Response {
    val body = try {
      val bodyMap = HashMap<String, String>()
      session.parseBody(bodyMap)
      bodyMap["postData"] ?: ""
    } catch (e: Exception) {
      Logger.error(TAG, "Failed to read request body", e)
      return cors(
        jsonResponse(
          Status.BAD_REQUEST,
          failure(null, -32700, "Parse error: could not read the request body"),
        )
      )
    }

    val trimmed = body.trim()
    if (trimmed.isEmpty()) {
      return cors(
        jsonResponse(
          Status.BAD_REQUEST,
          failure(null, -32700, "Parse error: empty request body"),
        )
      )
    }
    return cors(
      if (trimmed.startsWith("[")) {
        handleBatch(trimmed)
      } else {
        handleSingle(trimmed)
      }
    )
  }

  private fun handleSingle(body: String): Response {
    val request = try {
      JSONObject(body)
    } catch (e: JSONException) {
      return jsonResponse(
        Status.BAD_REQUEST,
        failure(null, -32700, "Parse error: request body is not a JSON object"),
      )
    }
    val response = dispatch(request) ?: return accepted()
    return jsonResponse(Status.OK, response)
  }

  private fun handleBatch(body: String): Response {
    val batch = try {
      JSONArray(body)
    } catch (e: JSONException) {
      return jsonResponse(
        Status.BAD_REQUEST,
        failure(null, -32700, "Parse error: request body is not a JSON array"),
      )
    }
    if (batch.length() == 0) {
      return jsonResponse(
        Status.BAD_REQUEST,
        failure(null, -32600, "Invalid Request: empty batch"),
      )
    }
    if (batch.length() > MAX_BATCH_SIZE) {
      return jsonResponse(
        Status.BAD_REQUEST,
        failure(null, -32600, "Invalid Request: batch has more than $MAX_BATCH_SIZE requests"),
      )
    }
    val responses = JSONArray()
    for (index in 0 until batch.length()) {
      val item = batch.opt(index)
      if (item !is JSONObject) {
        responses.put(failure(null, -32600, "Invalid Request: batch entry is not an object"))
        continue
      }
      dispatch(item)?.let { responses.put(it) }
    }
    if (responses.length() == 0) {
      // The batch only contained notifications.
      return accepted()
    }
    return jsonResponse(Status.OK, responses)
  }

  /**
   * Handle one JSON-RPC message. Returns null for notifications, which must not be answered.
   */
  private fun dispatch(request: JSONObject): JSONObject? {
    val rawId = request.opt("id")
    val hasId = request.has("id") && !request.isNull("id")
    val id: Any? = if (hasId) rawId else null
    val jsonrpc = request.optString("jsonrpc", "")
    val method = request.optString("method", "")

    if (jsonrpc != "2.0" || method.isEmpty()) {
      return failure(id, -32600, "Invalid Request: expected a JSON-RPC 2.0 request with a method")
    }

    val params: JSONObject = when (val rawParams = request.opt("params")) {
      null, JSONObject.NULL -> JSONObject()
      is JSONObject -> rawParams
      else -> return failure(id, -32602, "Invalid params: params must be an object")
    }

    if (!hasId) {
      // Notifications: acknowledge without a body.
      Logger.debug(TAG, "MCP notification: $method")
      return null
    }

    return try {
      when (method) {
        "initialize" -> success(id, initializeResult(params))
        "ping" -> success(id, JSONObject())
        "tools/list" -> success(id, toolsListResult())
        "tools/call" -> success(id, callToolResult(params))
        "resources/list" -> success(id, resourcesListResult())
        "resources/templates/list" -> success(
          id,
          JSONObject().put("resourceTemplates", JSONArray()),
        )
        "resources/read" -> success(id, readResourceResult(params))
        "prompts/list" -> success(id, JSONObject().put("prompts", JSONArray()))
        "logging/setLevel" -> success(id, JSONObject())
        else -> throw RpcException(-32601, "Method not found: $method")
      }
    } catch (e: RpcException) {
      failure(id, e.code, e.message ?: "Request failed")
    } catch (e: Exception) {
      Logger.error(TAG, "Error handling $method", e)
      failure(id, -32603, "Internal error: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  /** Test seam: runs the same code path as [dispatch] without an HTTP request. */
  internal fun dispatchForTest(request: JSONObject): JSONObject? = dispatch(request)

  private fun initializeResult(params: JSONObject): JSONObject {    val requested = params.optString("protocolVersion", "")
    val negotiated =
      if (requested in SUPPORTED_PROTOCOL_VERSIONS) requested else LATEST_PROTOCOL_VERSION
    return JSONObject().apply {
      put("protocolVersion", negotiated)
      put(
        "capabilities",
        JSONObject().apply {
          put("tools", JSONObject().put("listChanged", false))
          put(
            "resources",
            JSONObject().apply {
              put("subscribe", false)
              put("listChanged", false)
            },
          )
          put("prompts", JSONObject().put("listChanged", false))
          put("logging", JSONObject())
        },
      )
      put(
        "serverInfo",
        JSONObject().apply {
          put("name", SERVER_NAME)
          put("title", SERVER_TITLE)
          put("version", SERVER_VERSION)
        },
      )
      put("instructions", INSTRUCTIONS.replace("%PORT%", port.toString()))
    }
  }

  // endregion

  // region Tools

  private fun toolsListResult(): JSONObject {
    val tools = JSONArray()

    tools.put(
      tool(
        name = "get_logs",
        title = "Get logs",
        description = "Read buffered logcat entries from the device. Supports minimum priority, " +
          "tag, keyword, application package filters, pagination from the newest entry and an " +
          "incremental cursor (`since_seq`). Use `format=\"json\"` for machine-readable output.",
        readOnly = true,
        properties = JSONObject()
          .put("priority", priorityProperty())
          .put("tag", stringProperty("Only keep logs whose tag contains this text (case-insensitive)."))
          .put("keyword", stringProperty("Only keep logs whose message or tag contains this text."))
          .put("package", stringProperty("Only keep logs from this application package (see get_packages)."))
          .put("limit", integerProperty("Maximum entries to return (default 100, max 5000).", 1, 5000))
          .put("offset", integerProperty("Skip this many of the newest matching entries (default 0).", 0, 100_000))
          .put("since_seq", integerProperty("Return only entries newer than this cursor. Default 0 = whole buffer.", 0, Long.MAX_VALUE))
          .put("format", formatProperty()),
        required = emptyList(),
      )
    )

    tools.put(
      tool(
        name = "search_logs",
        title = "Search logs",
        description = "Search buffered logs for a text query or regular expression, newest matches " +
          "returned in chronological order. Also supports priority, tag and package filters.",
        readOnly = true,
        properties = JSONObject()
          .put("query", stringProperty("Text or regular expression to search for."))
          .put("regex", booleanProperty("Treat `query` as a Java regular expression (default false)."))
          .put("priority", priorityProperty())
          .put("tag", stringProperty("Only search logs whose tag contains this text."))
          .put("package", stringProperty("Only search logs from this application package."))
          .put("limit", integerProperty("Maximum matches to return (default 50, max 1000).", 1, 1000))
          .put("format", formatProperty()),
        required = listOf("query"),
      )
    )

    tools.put(
      tool(
        name = "get_log_stats",
        title = "Get log statistics",
        description = "Summarise the buffered logs: counts by priority, error count, top tags and " +
          "buffer/bounds information.",
        readOnly = true,
        properties = JSONObject(),
        required = emptyList(),
      )
    )

    tools.put(
      tool(
        name = "get_session_status",
        title = "Get session status",
        description = "Report the logcat session state (active/paused/recording), buffer usage, MCP " +
          "endpoint, bound address and client counts.",
        readOnly = true,
        properties = JSONObject(),
        required = emptyList(),
      )
    )

    tools.put(
      tool(
        name = "clear_logs",
        title = "Clear buffered logs",
        description = "Drop every log currently buffered by the MCP server. The running logcat " +
          "session keeps capturing, so new logs appear immediately afterwards.",
        readOnly = false,
        properties = JSONObject(),
        required = emptyList(),
      )
    )

    tools.put(
      tool(
        name = "wait_for_logs",
        title = "Wait for new logs",
        description = "Long-poll until at least one log newer than `since_seq` arrives or the " +
          "timeout expires, then return the new entries. Pass the `latest_seq` from a previous " +
          "response as `since_seq` to tail the device in real time.",
        readOnly = true,
        properties = JSONObject()
          .put("since_seq", integerProperty("Return only entries newer than this cursor. Default = current head.", 0, Long.MAX_VALUE))
          .put("timeout_ms", integerProperty("Maximum time to wait in milliseconds (default 10000, max 60000).", 0, 60_000))
          .put("priority", priorityProperty())
          .put("tag", stringProperty("Only return logs whose tag contains this text."))
          .put("keyword", stringProperty("Only return logs whose message or tag contains this text."))
          .put("package", stringProperty("Only return logs from this application package."))
          .put("limit", integerProperty("Maximum entries to return (default 200, max 5000).", 1, 5000))
          .put("format", formatProperty()),
        required = emptyList(),
      )
    )

    tools.put(
      tool(
        name = "get_device_info",
        title = "Get device information",
        description = "Report the Android device identity (manufacturer, model, OS version, ABIs) " +
          "and the LogcatReader app version, together with the MCP endpoint details.",
        readOnly = true,
        properties = JSONObject(),
        required = emptyList(),
      )
    )

    tools.put(
      tool(
        name = "get_packages",
        title = "List installed packages",
        description = "List installed application packages with their UIDs, optionally filtered by " +
          "a name substring. Useful for finding the `package` argument of get_logs/search_logs.",
        readOnly = true,
        properties = JSONObject()
          .put("query", stringProperty("Only return packages whose name contains this text."))
          .put("limit", integerProperty("Maximum packages to return (default 100, max 500).", 1, 500)),
        required = emptyList(),
      )
    )

    return JSONObject().put("tools", tools)
  }

  private fun tool(
    name: String,
    title: String,
    description: String,
    readOnly: Boolean,
    properties: JSONObject,
    required: List<String>,
  ): JSONObject = JSONObject().apply {
    put("name", name)
    put("title", title)
    put("description", description)
    put("inputSchema", inputSchema(properties, required))
    put(
      "annotations",
      JSONObject().apply {
        put("title", title)
        put("readOnlyHint", readOnly)
        put("destructiveHint", false)
        put("idempotentHint", readOnly)
        put("openWorldHint", false)
      },
    )
  }

  private fun inputSchema(properties: JSONObject, required: List<String>): JSONObject =
    JSONObject().apply {
      put("type", "object")
      put("properties", properties)
      put("required", JSONArray(required))
      put("additionalProperties", false)
    }

  private fun stringProperty(description: String): JSONObject =
    JSONObject().put("type", "string").put("description", description)

  private fun booleanProperty(description: String): JSONObject =
    JSONObject().put("type", "boolean").put("description", description)

  private fun integerProperty(description: String, minimum: Int, maximum: Int): JSONObject =
    JSONObject().put("type", "integer").put("description", description)
      .put("minimum", minimum).put("maximum", maximum)

  private fun integerProperty(description: String, minimum: Int, maximum: Long): JSONObject =
    JSONObject().put("type", "integer").put("description", description)
      .put("minimum", minimum).put("maximum", maximum)

  private fun formatProperty(): JSONObject = JSONObject().apply {
    put("type", "string")
    put("description", "Output format: \"text\" (default, human readable) or \"json\" (machine readable).")
    put("enum", JSONArray(listOf("text", "json")))
  }

  private fun priorityProperty(): JSONObject = JSONObject().apply {
    put("type", "string")
    put("description", "Minimum priority to include: VERBOSE, DEBUG, INFO, WARNING, ERROR, ASSERT or FATAL.")
    put(
      "enum",
      JSONArray(
        listOf("VERBOSE", "DEBUG", "INFO", "WARNING", "ERROR", "ASSERT", "FATAL")
      ),
    )
  }

  private fun callToolResult(params: JSONObject): JSONObject {
    val name = params.optString("name", "")
    if (name.isEmpty()) {
      throw RpcException(-32602, "Invalid params: tools/call requires a tool name")
    }
    val arguments = when (val raw = params.opt("arguments")) {
      null, JSONObject.NULL -> JSONObject()
      is JSONObject -> raw
      else -> throw RpcException(-32602, "Invalid params: arguments must be an object")
    }
    return try {
      when (name) {
        "get_logs" -> callGetLogs(arguments)
        "search_logs" -> callSearchLogs(arguments)
        "get_log_stats" -> callGetLogStats()
        "get_session_status" -> callGetSessionStatus()
        "clear_logs" -> callClearLogs()
        "wait_for_logs" -> callWaitForLogs(arguments)
        "get_device_info" -> callGetDeviceInfo()
        "get_packages" -> callGetPackages(arguments)
        else -> textResult("Unknown tool: $name", isError = true)
      }
    } catch (e: RpcException) {
      throw e
    } catch (e: IllegalArgumentException) {
      textResult("Error: ${e.message}", isError = true)
    } catch (e: Exception) {
      Logger.error(TAG, "Tool $name failed", e)
      textResult("Internal error: ${e.message ?: e.javaClass.simpleName}", isError = true)
    }
  }

  /** Parsed log filter shared by the log-reading tools. */
  private class LogQuery(
    val priorityIndex: Int?,
    val tag: String?,
    val keyword: String?,
    val regex: Regex?,
    val uid: Int?,
  ) {
    fun matches(log: Log): Boolean {
      if (priorityIndex != null && PRIORITY_ORDER.indexOf(log.priority) < priorityIndex) {
        return false
      }
      if (uid != null && log.uid?.value != uid.toString()) {
        return false
      }
      if (tag != null && !log.tag.contains(tag, ignoreCase = true)) {
        return false
      }
      if (regex != null) {
        return regex.containsMatchIn(log.msg) || regex.containsMatchIn(log.tag)
      }
      if (keyword != null) {
        return log.msg.contains(keyword, ignoreCase = true) ||
          log.tag.contains(keyword, ignoreCase = true)
      }
      return true
    }
  }

  private fun parseQuery(args: JSONObject, keywordKey: String = "keyword"): LogQuery {
    val priorityText = args.optString("priority", "").trim()
    val priorityIndex = if (priorityText.isEmpty()) {
      null
    } else {
      val priority = PRIORITY_ORDER.firstOrNull {
        it.name.equals(priorityText, ignoreCase = true) ||
          it.value.equals(priorityText, ignoreCase = true)
      } ?: throw IllegalArgumentException("unknown priority '$priorityText'")
      PRIORITY_ORDER.indexOf(priority)
    }

    val tag = args.optString("tag", "").trim().ifEmpty { null }
    val rawKeyword = args.optString(keywordKey, "").trim().ifEmpty { null }

    var uid: Int? = null
    val packageName = args.optString("package", "").trim()
    if (packageName.isNotEmpty()) {
      uid = infoProvider.packageUid(packageName)
        ?: throw IllegalArgumentException("package '$packageName' is not installed")
    }

    val regex = if (args.optBoolean("regex", false) && rawKeyword != null) {
      try {
        Regex(rawKeyword, RegexOption.IGNORE_CASE)
      } catch (e: Exception) {
        throw IllegalArgumentException("invalid regular expression: ${e.message}")
      }
    } else {
      null
    }

    return LogQuery(
      priorityIndex = priorityIndex,
      tag = tag,
      keyword = if (regex == null) rawKeyword else null,
      regex = regex,
      uid = uid,
    )
  }

  private fun callGetLogs(args: JSONObject): JSONObject {
    val query = parseQuery(args)
    val limit = args.optInt("limit", 100).coerceIn(1, 5000)
    val offset = args.optInt("offset", 0).coerceAtLeast(0)
    val sinceSeq = args.optLong("since_seq", 0L).coerceAtLeast(0L)
    val format = args.optString("format", "text")

    val snapshot = snapshot()
    val entries = snapshot.filter { it.seq > sinceSeq && query.matches(it.log) }
    val total = entries.size
    val endExclusive = (total - offset).coerceIn(0, total)
    val start = (endExclusive - limit).coerceAtLeast(0)
    val page = if (start < endExclusive) entries.subList(start, endExclusive) else emptyList()
    val latest = snapshot.lastOrNull()?.seq ?: 0L

    val header = buildList {
      add("Showing ${page.size} of $total matching logs (offset=$offset, limit=$limit)")
      if (sinceSeq > 0L) add("Incremental read: since_seq=$sinceSeq")
      add("latest_seq=$latest — pass this as since_seq in the next call to fetch only newer logs")
      add("buffered=${snapshot.size}, errors=${bufferedErrorCount()}")
    }
    return logsResult(page, header, format, latest, snapshot.size)
  }

  private fun callSearchLogs(args: JSONObject): JSONObject {
    val rawQuery = args.optString("query", "")
    if (rawQuery.isBlank()) {
      return textResult("Error: 'query' parameter is required", isError = true)
    }
    val query = parseQuery(args, keywordKey = "query")
    val limit = args.optInt("limit", 50).coerceIn(1, 1000)
    val format = args.optString("format", "text")

    val snapshot = snapshot()
    val matches = snapshot.filter { query.matches(it.log) }.takeLast(limit)
    val latest = snapshot.lastOrNull()?.seq ?: 0L
    val header = buildList {
      add("Search results for \"$rawQuery\" (${matches.size} of ${snapshot.size} buffered logs, limit=$limit)")
      add("latest_seq=$latest")
    }
    return logsResult(matches, header, format, latest, snapshot.size)
  }

  /**
   * Long-poll for new logs so MCP clients can tail the device in real time. Blocks until at
   * least one log newer than the caller's cursor arrives, or the timeout expires.
   */
  private fun callWaitForLogs(args: JSONObject): JSONObject {
    val query = parseQuery(args)
    val sinceSeqArg = args.optLong("since_seq", 0L).coerceAtLeast(0L)
    val timeoutMs = args.optLong("timeout_ms", 10_000L).coerceIn(0L, 60_000L)
    val limit = args.optInt("limit", 200).coerceIn(1, 5000)
    val format = args.optString("format", "text")

    // With no cursor, start at the current head so already-buffered logs are not reported as new.
    val startSeq = if (sinceSeqArg > 0L) sinceSeqArg else latestSeq()
    val deadline = System.currentTimeMillis() + timeoutMs

    fun collect(): List<BufferedLog> =
      snapshot().filter { it.seq > startSeq && query.matches(it.log) }.takeLast(limit)

    var newLogs = collect()
    while (newLogs.isEmpty() && System.currentTimeMillis() < deadline) {
      val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
      // Cap each wait at one second so a missed wake-up cannot stall real-time reads.
      runBlocking {
        withTimeoutOrNull(remaining.coerceAtMost(1000L)) { newLogSignal.receive() }
      }
      newLogs = collect()
    }

    val latest = latestSeq()
    val header = buildList {
      if (newLogs.isEmpty()) {
        add("No new logs within ${timeoutMs}ms (latest_seq=$latest).")
      } else {
        add("${newLogs.size} new log(s) since seq $startSeq.")
      }
      add("latest_seq=$latest — pass this as since_seq in the next wait_for_logs call")
    }
    return logsResult(newLogs, header, format, latest, snapshot().size)
  }

  private fun callGetLogStats(): JSONObject {
    val snapshot = snapshot()
    val session = logcatSession
    val priorityCounts = linkedMapOf<String, Int>()
    for (priority in PRIORITY_ORDER) {
      priorityCounts[priority.name] = 0
    }
    for (entry in snapshot) {
      priorityCounts[entry.log.priority.name] = (priorityCounts[entry.log.priority.name] ?: 0) + 1
    }
    val tagCounts = snapshot.groupingBy { it.log.tag }.eachCount()
      .entries.sortedByDescending { it.value }.take(20)

    val state = McpRuntime.state.value
    val json = JSONObject()
      .put("total_buffered_logs", snapshot.size)
      .put("buffer_capacity", MAX_BUFFER_SIZE)
      .put("error_logs", bufferedErrorCount())
      .put("session_status", sessionStatusText())
      .put("session_active", session?.isActive ?: false)
      .put("session_paused", session?.isPaused ?: false)
      .put("recording", session?.isRecording ?: false)
      .put("mcp_running", running)
      .put("port", port)
      .put("bind_address", bindAddress)
      .put("lan_access", lanAccess)
      .put("mcp_url", state.loopbackMcpUrl)
      .put("sse_clients", sseClients.size)
      .put("requests_served", requestCount.get())
      .put(
        "sequence_range",
        JSONObject()
          .put("first", snapshot.firstOrNull()?.seq ?: 0)
          .put("last", snapshot.lastOrNull()?.seq ?: 0),
      )
    val byPriority = JSONObject()
    for ((priority, count) in priorityCounts) {
      byPriority.put(priority, count)
    }
    json.put("by_priority", byPriority)
    val topTags = JSONArray()
    for ((tag, count) in tagCounts) {
      topTags.put(JSONObject().put("tag", tag).put("count", count))
    }
    json.put("top_tags", topTags)
    return textResult(json.toString(2))
  }

  private fun callGetSessionStatus(): JSONObject {
    val session = logcatSession
    val text = buildString {
      appendLine("=== Logcat session ===")
      appendLine("Status: ${sessionStatusText()}")
      appendLine("Active: ${session?.isActive ?: false}")
      appendLine("Paused: ${session?.isPaused ?: false}")
      appendLine("Recording: ${session?.isRecording ?: false}")
      appendLine("Buffered logs: ${snapshot().size}")
      appendLine("Collector running: ${logCollectionJob?.isActive ?: false}")
      appendLine()
      appendLine("=== MCP server ===")
      appendLine("Running: $running")
      appendLine("Address: $bindAddress:$port (LAN access: $lanAccess)")
      appendLine("Loopback MCP URL: ${McpRuntime.state.value.loopbackMcpUrl}")
      appendLine("Web UI: ${McpRuntime.state.value.webUiUrl}")
      appendLine("Uptime: ${uptimeMillis()} ms")
      appendLine("Requests served: ${requestCount.get()}")
      appendLine("SSE clients: ${sseClients.size}")
      appendLine("Protocol: $LATEST_PROTOCOL_VERSION (supports ${SUPPORTED_PROTOCOL_VERSIONS.joinToString()})")
    }
    return textResult(text)
  }

  private fun callClearLogs(): JSONObject {
    synchronized(bufferLock) {
      logBuffer.clear()
      errorLogCount = 0
    }
    McpRuntime.setLogStats(0, 0, null)
    return textResult("Cleared the log buffer. 0 logs buffered.")
  }

  private fun callGetDeviceInfo(): JSONObject {
    val text = buildString {
      appendLine("=== Device ===")
      val info = infoProvider.deviceInfo()
      if (info.isEmpty()) {
        appendLine("(device information unavailable)")
      } else {
        for ((key, value) in info) {
          appendLine("$key: $value")
        }
      }
      appendLine()
      appendLine("=== MCP ===")
      appendLine("port: $port")
      appendLine("bind_address: $bindAddress")
      appendLine("lan_access: $lanAccess")
      appendLine("loopback_url: ${McpRuntime.state.value.loopbackMcpUrl}")
      appendLine("web_ui: ${McpRuntime.state.value.webUiUrl}")
      appendLine("server_version: $SERVER_VERSION")
      appendLine("protocol_version: $LATEST_PROTOCOL_VERSION")
      appendLine("adb_hint: adb forward tcp:$port tcp:$port")
    }
    return textResult(text)
  }

  private fun callGetPackages(args: JSONObject): JSONObject {
    val query = args.optString("query", "")
    val limit = args.optInt("limit", 100).coerceIn(1, 500)
    val packages = infoProvider.installedPackages(query, limit)
    if (packages.isEmpty()) {
      return textResult(
        if (query.isBlank()) {
          "No packages reported by the device."
        } else {
          "No installed package matches \"$query\"."
        }
      )
    }
    val text = buildString {
      appendLine("${packages.size} package(s)${if (query.isBlank()) "" else " matching \"$query\""}:")
      for ((name, uid) in packages) {
        appendLine("$name (uid=$uid)")
      }
    }
    return textResult(text)
  }

  private fun sessionStatusText(): String {
    val session = logcatSession ?: return "No logcat session"
    return when {
      session.isActive && session.isPaused -> "Paused"
      session.isActive -> "Active"
      else -> "Inactive"
    }
  }

  private fun uptimeMillis(): Long {
    val started = startedAt.get()
    return if (started == 0L) 0L else System.currentTimeMillis() - started
  }

  private fun logsResult(
    page: List<BufferedLog>,
    header: List<String>,
    format: String,
    latestSeq: Long,
    bufferedCount: Int,
  ): JSONObject {
    if (format.equals("json", ignoreCase = true)) {
      val logs = JSONArray()
      for (entry in page) {
        logs.put(logJson(entry))
      }
      val payload = JSONObject().apply {
        put("success", true)
        put("logs", logs)
        put(
          "meta",
          JSONObject().apply {
            put("count", page.size)
            put("latestSeq", latestSeq)
            put("buffered", bufferedCount)
            put("errors", bufferedErrorCount())
            put("header", JSONArray(header))
          },
        )
      }
      return textResult(payload.toString())
    }
    val text = buildString {
      header.forEach { appendLine(it) }
      appendLine("---")
      for (entry in page) {
        appendLine(entry.log.toString())
      }
    }
    return textResult(text)
  }

  private fun logJson(entry: BufferedLog): JSONObject {
    val log = entry.log
    return JSONObject().apply {
      put("seq", entry.seq)
      put("id", log.id)
      put("date", log.date)
      put("time", log.time)
      put("timestamp", "${log.date} ${log.time}")
      put("uid", log.uid?.value ?: "")
      put("pid", log.pid)
      put("tid", log.tid)
      put("priority", log.priority.name)
      put("level", log.priority.value)
      put("tag", log.tag)
      put("message", log.msg)
    }
  }

  private fun logsToJson(logs: List<Log>): String {
    val array = JSONArray()
    for (log in logs) {
      array.put(
        JSONObject().apply {
          put("id", log.id)
          put("date", log.date)
          put("time", log.time)
          put("uid", log.uid?.value ?: "")
          put("pid", log.pid)
          put("tid", log.tid)
          put("priority", log.priority.name)
          put("level", log.priority.value)
          put("tag", log.tag)
          put("message", log.msg)
        }
      )
    }
    return array.toString()
  }

  private fun textResult(text: String, isError: Boolean = false): JSONObject =
    JSONObject().apply {
      put(
        "content",
        JSONArray().put(
          JSONObject().apply {
            put("type", "text")
            put("text", text)
          }
        ),
      )
      if (isError) put("isError", true)
    }

  // endregion

  // region Resources

  private fun resourcesListResult(): JSONObject {
    val resources = JSONArray()
    resources.put(
      JSONObject().apply {
        put("uri", "logcat://status")
        put("name", "LogcatReader status")
        put("title", "LogcatReader status")
        put("description", "JSON snapshot of the MCP server, logcat session and buffer statistics.")
        put("mimeType", "application/json")
      }
    )
    resources.put(
      JSONObject().apply {
        put("uri", "logcat://logs/recent")
        put("name", "Recent logs")
        put("title", "Recent logs")
        put("description", "Most recent buffered logcat entries as plain text. " +
          "Append ?limit=N (max 5000, default 200) to change the count.")
        put("mimeType", "text/plain")
      }
    )
    return JSONObject().put("resources", resources)
  }

  private fun readResourceResult(params: JSONObject): JSONObject {
    val uri = params.optString("uri", "").trim()
    if (uri.isEmpty()) {
      throw RpcException(-32602, "Invalid params: resources/read requires a uri")
    }
    val text: String
    val mimeType: String
    when {
      uri.startsWith("logcat://status") -> {
        text = healthPayload().toString(2)
        mimeType = "application/json"
      }
      uri.startsWith("logcat://logs/recent") -> {
        val requestedLimit = uri.substringAfter("limit=", "")
          .takeWhile { it.isDigit() }
          .toIntOrNull() ?: 200
        text = recentLogsText(requestedLimit.coerceIn(1, 5000))
        mimeType = "text/plain"
      }
      else -> throw RpcException(-32602, "Unknown resource: $uri")
    }
    return JSONObject().apply {
      put(
        "contents",
        JSONArray().put(
          JSONObject().apply {
            put("uri", uri)
            put("mimeType", mimeType)
            put("text", text)
          }
        ),
      )
    }
  }

  /**
   * Most recent [limit] logs as plain text lines, used by the expanded floating window.
   *
   * Reads the same thread-safe buffer as the MCP tools, so the overlay never duplicates capture.
   */
  fun recentLogLines(limit: Int): List<String> =
    snapshot().takeLast(limit.coerceIn(1, 500)).map { it.log.toString() }

  private fun recentLogsText(limit: Int): String {
    val entries = snapshot().takeLast(limit.coerceIn(1, 5000))
    return buildString {
      appendLine("${entries.size} most recent of ${snapshot().size} buffered logs (latest_seq=${latestSeq()}):")
      appendLine("---")
      for (entry in entries) {
        appendLine(entry.log.toString())
      }
    }
  }

  // endregion

  // region SSE

  private class SseClient {
    val queue = LinkedBlockingQueue<String>(256)

    @Volatile
    var closed = false

    val createdAt = System.currentTimeMillis()

    fun offer(event: String) {
      if (closed) return
      if (!queue.offer(event)) {
        // Slow client: drop the oldest pending event so the newest logs still flow.
        queue.poll()
        queue.offer(event)
      }
    }

    fun close() {
      closed = true
      queue.offer(SSE_CLOSE_EVENT)
    }
  }

  private inner class SseStream(private val client: SseClient) : InputStream() {
    private var pending: ByteArray? = null
    private var pendingOffset = 0

    override fun read(): Int {
      val single = ByteArray(1)
      val read = read(single, 0, 1)
      return if (read <= 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
      if (len == 0) return 0
      while (true) {
        val current = pending
        if (current != null) {
          val count = minOf(len, current.size - pendingOffset)
          System.arraycopy(current, pendingOffset, b, off, count)
          pendingOffset += count
          if (pendingOffset >= current.size) {
            pending = null
            pendingOffset = 0
          }
          return count
        }
        if (client.closed) return -1
        val next = try {
          client.queue.poll(SSE_KEEPALIVE_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
          Thread.currentThread().interrupt()
          return -1
        }
        if (client.closed) return -1
        when {
          next == null -> pending = SSE_KEEPALIVE_BYTES
          next == SSE_CLOSE_EVENT -> return -1
          else -> pending = next.toByteArray(Charsets.UTF_8)
        }
      }
    }

    override fun close() {
      releaseSseClient(client)
      super.close()
    }
  }

  private fun handleMcpSse(): Response {
    if (sseClients.size >= MAX_SSE_CLIENTS) {
      return cors(
        jsonResponse(
          Status.SERVICE_UNAVAILABLE,
          JSONObject().put("error", "Too many event stream clients (max $MAX_SSE_CLIENTS)"),
        )
      )
    }
    val client = SseClient()
    sseClients.add(client)
    McpRuntime.setSseClients(sseClients.size)
    val response = newChunkedResponse(Status.OK, "text/event-stream", SseStream(client))
    response.addHeader("Cache-Control", "no-cache, no-transform")
    response.addHeader("Connection", "keep-alive")
    response.addHeader("X-Accel-Buffering", "no")
    return cors(response)
  }

  private fun releaseSseClient(client: SseClient) {
    client.close()
    sseClients.remove(client)
    McpRuntime.setSseClients(sseClients.size)
  }

  /** Drops streams whose reader is gone; the lifetime cap prevents unbounded accumulation. */
  private fun startSseJanitor() {
    sseJanitorJob?.cancel()
    sseJanitorJob = scope.launch {
      while (isActive) {
        delay(30_000L)
        val now = System.currentTimeMillis()
        val expired = sseClients.filter { now - it.createdAt > SSE_MAX_LIFETIME_MS }
        for (client in expired) {
          releaseSseClient(client)
        }
      }
    }
  }

  // endregion

  // region HTTP helpers

  private fun healthPayload(): JSONObject {
    val session = logcatSession
    return JSONObject().apply {
      put("status", if (running) "ok" else "stopped")
      put("server", SERVER_NAME)
      put("version", SERVER_VERSION)
      put("protocolVersion", LATEST_PROTOCOL_VERSION)
      put("port", port)
      put("bindAddress", bindAddress)
      put("lanAccess", lanAccess)
      put("mcpUrl", "http://$MCP_LOOPBACK_ADDRESS:$port/mcp")
      put("webUiUrl", "http://$MCP_LOOPBACK_ADDRESS:$port/")
      put("logs", snapshot().size)
      put("errors", bufferedErrorCount())
      put("latestSeq", latestSeq())
      put("uptimeMs", uptimeMillis())
      put("requests", requestCount.get())
      put("sseClients", sseClients.size)
      put(
        "session",
        JSONObject().apply {
          put("active", session?.isActive ?: false)
          put("paused", session?.isPaused ?: false)
          put("recording", session?.isRecording ?: false)
        },
      )
    }
  }

  private fun success(id: Any?, result: JSONObject): JSONObject = JSONObject().apply {
    put("jsonrpc", "2.0")
    put("id", id ?: JSONObject.NULL)
    put("result", result)
  }

  private fun failure(id: Any?, code: Int, message: String): JSONObject = JSONObject().apply {
    put("jsonrpc", "2.0")
    put("id", id ?: JSONObject.NULL)
    put("error", JSONObject().apply {
      put("code", code)
      put("message", message)
    })
  }

  private fun jsonResponse(status: Status, payload: JSONObject): Response =
    newFixedLengthResponse(status, JSON_MIME, payload.toString())

  private fun jsonResponse(status: Status, payload: JSONArray): Response =
    newFixedLengthResponse(status, JSON_MIME, payload.toString())

  private fun accepted(): Response =
    newFixedLengthResponse(Status.ACCEPTED, JSON_MIME, "")

  private fun noContent(): Response =
    newFixedLengthResponse(Status.NO_CONTENT, "text/plain", "")

  private fun cors(response: Response): Response {
    response.addHeader("Access-Control-Allow-Origin", "*")
    response.addHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS")
    response.addHeader(
      "Access-Control-Allow-Headers",
      "Content-Type, Accept, Authorization, Mcp-Session-Id, MCP-Protocol-Version",
    )
    response.addHeader("Access-Control-Expose-Headers", "Mcp-Session-Id, MCP-Protocol-Version")
    response.addHeader("MCP-Protocol-Version", LATEST_PROTOCOL_VERSION)
    return response
  }

  // endregion

  private class RpcException(val code: Int, message: String) : Exception(message)

  /**
   * Builds the socket address for the listener. Kept separate so tests can assert the
   * loopback-by-default behaviour without starting a server.
   */
  internal fun listenAddress(): InetSocketAddress = InetSocketAddress(bindAddress, port)

  // region lifecycle

  /** Starts the listener, returning false (with [startError] set) when the port is unusable. */
  fun startServer(): Boolean {
    if (running) return true
    startedAt.set(System.currentTimeMillis())
    lastStartError = null
    return try {
      start(SOCKET_READ_TIMEOUT, false)
      running = true
      Logger.info(TAG, "MCP server listening on $bindAddress:$port (LAN=$lanAccess)")
      Logger.info(TAG, "MCP endpoint: http://$MCP_LOOPBACK_ADDRESS:$port/mcp, web UI: http://$MCP_LOOPBACK_ADDRESS:$port/")
      startStatusTicker()
      startSseJanitor()
      true
    } catch (e: IOException) {
      running = false
      lastStartError = e.message ?: "failed to bind $bindAddress:$port"
      Logger.error(TAG, "Failed to start MCP server on $bindAddress:$port", e)
      false
    } catch (e: Exception) {
      running = false
      lastStartError = e.message ?: e.javaClass.simpleName
      Logger.error(TAG, "Failed to start MCP server", e)
      false
    }
  }

  /** Restarts the listener, e.g. after the port or bind mode changed. */
  fun restartServer(): Boolean {
    stopServer()
    synchronized(scopeLock) {
      if (scope.coroutineContext[Job]?.isActive != true) {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
      }
    }
    return startServer()
  }

  private fun startStatusTicker() {
    statusJob?.cancel()
    statusJob = scope.launch {
      while (isActive) {
        val session = logcatSession
        McpRuntime.setSession(
          active = session?.isActive ?: false,
          paused = session?.isPaused ?: false,
        )
        synchronized(bufferLock) {
          McpRuntime.setLogStats(logBuffer.size, errorLogCount, logBuffer.lastOrNull()?.log?.tag)
        }
        delay(1000L)
      }
    }
  }

  fun stopServer() {
    statusJob?.cancel()
    statusJob = null
    sseJanitorJob?.cancel()
    sseJanitorJob = null
    logCollectionJob?.cancel()
    logCollectionJob = null
    for (client in sseClients) {
      client.close()
    }
    sseClients.clear()
    McpRuntime.setSseClients(0)
    synchronized(bufferLock) {
      logBuffer.clear()
      errorLogCount = 0
    }
    running = false
    try {
      closeAllConnections()
      stop()
    } catch (e: Exception) {
      Logger.error(TAG, "Error stopping MCP server", e)
    }
    synchronized(scopeLock) {
      scope.cancel()
    }
    McpRuntime.setLogStats(0, 0, null)
    Logger.info(TAG, "MCP server stopped")
  }

  // endregion
}
