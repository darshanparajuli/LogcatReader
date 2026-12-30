package com.dp.logcatapp.services

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Protocol-level tests for the MCP server.
 *
 * These run on the JVM: [McpLogServer.dispatchForTest] is the same code path the HTTP layer uses,
 * and no socket, Android runtime or logcat session is involved.
 */
class McpLogServerTest {

  private fun newServer(port: Int = 8765): McpLogServer = McpLogServer(port = port)

  private fun request(method: String, params: JSONObject? = null, id: Any? = 1): JSONObject =
    JSONObject().apply {
      put("jsonrpc", "2.0")
      put("method", method)
      if (params != null) put("params", params)
      if (id != null) put("id", id)
    }

  private fun toolCall(name: String, arguments: JSONObject = JSONObject()): JSONObject = request(
    method = "tools/call",
    params = JSONObject().put("name", name).put("arguments", arguments),
  )

  private fun textOf(result: JSONObject): String =
    result.getJSONArray("content").getJSONObject(0).getString("text")

  private fun isError(response: JSONObject): Boolean =
    response.getJSONObject("result").optBoolean("isError", false)

  @Test
  fun `initialize negotiates the latest protocol version`() {
    val response = newServer().dispatchForTest(request("initialize"))!!
    val result = response.getJSONObject("result")

    assertEquals("2.0", response.getString("jsonrpc"))
    assertEquals(1, response.getInt("id"))
    assertEquals(McpLogServer.LATEST_PROTOCOL_VERSION, result.getString("protocolVersion"))
    assertEquals(McpLogServer.SERVER_NAME, result.getJSONObject("serverInfo").getString("name"))
    assertNotNull(result.getJSONObject("capabilities").optJSONObject("tools"))
  }

  @Test
  fun `initialize honours a supported older protocol version`() {
    val params = JSONObject().put("protocolVersion", "2024-11-05")
    val result = newServer()
      .dispatchForTest(request("initialize", params))!!
      .getJSONObject("result")

    assertEquals("2024-11-05", result.getString("protocolVersion"))
  }

  @Test
  fun `initialize downgrades an unknown protocol version to the latest`() {
    val params = JSONObject().put("protocolVersion", "1999-01-01")
    val result = newServer()
      .dispatchForTest(request("initialize", params))!!
      .getJSONObject("result")

    assertEquals(McpLogServer.LATEST_PROTOCOL_VERSION, result.getString("protocolVersion"))
  }

  @Test
  fun `responses echo string ids verbatim`() {
    val response = newServer().dispatchForTest(request("ping", id = "id-42"))!!
    assertEquals("id-42", response.getString("id"))
  }

  @Test
  fun `notifications never get a response`() {
    assertNull(newServer().dispatchForTest(request("notifications/initialized", id = null)))
    assertNull(newServer().dispatchForTest(request("notifications/cancelled", id = null)))
  }

  @Test
  fun `ping returns an empty result object`() {
    val result = newServer().dispatchForTest(request("ping"))!!.getJSONObject("result")
    assertEquals(0, result.length())
  }

  @Test
  fun `tools list advertises every implemented tool`() {
    val tools = newServer()
      .dispatchForTest(request("tools/list"))!!
      .getJSONObject("result")
      .getJSONArray("tools")

    val names = buildSet {
      for (i in 0 until tools.length()) add(tools.getJSONObject(i).getString("name"))
    }

    assertEquals(
      setOf(
        "get_logs",
        "search_logs",
        "get_log_stats",
        "get_session_status",
        "clear_logs",
        "wait_for_logs",
        "get_device_info",
        "get_packages",
      ),
      names,
    )
  }

  @Test
  fun `every tool exposes an object input schema`() {
    val tools = newServer()
      .dispatchForTest(request("tools/list"))!!
      .getJSONObject("result")
      .getJSONArray("tools")

    for (i in 0 until tools.length()) {
      val tool = tools.getJSONObject(i)
      val schema = tool.getJSONObject("inputSchema")
      assertEquals("object", schema.getString("type"))
      assertTrue(tool.getString("name").isNotEmpty())
      assertTrue(tool.getString("description").isNotEmpty())
    }
  }

  @Test
  fun `unknown methods are reported as method not found`() {
    val error = newServer()
      .dispatchForTest(request("does/not/exist"))!!
      .getJSONObject("error")

    assertEquals(-32601, error.getInt("code"))
  }

  @Test
  fun `a request without a method is invalid`() {
    val response = newServer().dispatchForTest(
      JSONObject().put("jsonrpc", "2.0").put("id", 7)
    )!!
    assertEquals(-32600, response.getJSONObject("error").getInt("code"))
  }

  @Test
  fun `non object params are rejected`() {
    val response = newServer().dispatchForTest(
      JSONObject().put("jsonrpc", "2.0").put("id", 8).put("method", "ping")
        .put("params", "not-an-object")
    )!!
    assertEquals(-32602, response.getJSONObject("error").getInt("code"))
  }

  @Test
  fun `unknown tool names fail inside a successful rpc response`() {
    val response = newServer().dispatchForTest(toolCall("no_such_tool"))!!
    assertTrue(isError(response))
    assertTrue(textOf(response.getJSONObject("result")).contains("Unknown tool"))
  }

  @Test
  fun `tools call without a name is a protocol error`() {
    val response = newServer().dispatchForTest(
      request("tools/call", JSONObject().put("arguments", JSONObject()))
    )!!
    assertEquals(-32602, response.getJSONObject("error").getInt("code"))
  }

  @Test
  fun `get_log_stats reports an empty buffer`() {
    val response = newServer().dispatchForTest(toolCall("get_log_stats"))!!
    val stats = JSONObject(textOf(response.getJSONObject("result")))

    assertEquals(0, stats.getInt("total_buffered_logs"))
    assertEquals(0, stats.getInt("error_logs"))
  }

  @Test
  fun `search_logs requires a query`() {
    val response = newServer().dispatchForTest(toolCall("search_logs"))!!
    assertTrue(isError(response))
    assertTrue(textOf(response.getJSONObject("result")).contains("query"))
  }

  @Test
  fun `search_logs rejects an invalid regular expression`() {
    val args = JSONObject().put("query", "([unclosed").put("regex", true)
    val response = newServer().dispatchForTest(toolCall("search_logs", args))!!

    assertTrue(isError(response))
    assertTrue(textOf(response.getJSONObject("result")).contains("regular expression"))
  }

  @Test
  fun `search_logs rejects an unknown priority`() {
    val args = JSONObject().put("query", "x").put("priority", "LOUD")
    val response = newServer().dispatchForTest(toolCall("search_logs", args))!!

    assertTrue(isError(response))
    assertTrue(textOf(response.getJSONObject("result")).contains("unknown priority"))
  }

  @Test
  fun `wait_for_logs reports no new logs when the buffer is empty`() {
    val args = JSONObject().put("timeout_ms", 0).put("format", "json")
    val response = newServer().dispatchForTest(toolCall("wait_for_logs", args))!!
    val result = response.getJSONObject("result")

    assertTrue(!isError(response))
    val payload = textOf(result)
    assertTrue(payload.contains("\"logs\""))
  }

  @Test
  fun `device info never fails without an info provider`() {
    val response = newServer().dispatchForTest(toolCall("get_device_info"))!!
    assertTrue(!isError(response))
  }

  @Test
  fun `clear_logs empties the buffer`() {
    val response = newServer().dispatchForTest(toolCall("clear_logs"))!!
    assertTrue(!isError(response))
    assertTrue(textOf(response.getJSONObject("result")).contains("Cleared"))
  }

  @Test
  fun `resources list is exposed`() {
    val result = newServer()
      .dispatchForTest(request("resources/list"))!!
      .getJSONObject("result")

    assertNotNull(result.optJSONArray("resources"))
    assertTrue(result.getJSONArray("resources").length() > 0)
  }

  @Test
  fun `listen address defaults to loopback`() {
    val address = newServer(port = 9123).listenAddress()
    assertEquals("127.0.0.1", address.hostString)
    assertEquals(9123, address.port)
  }
}
