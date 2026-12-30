<img src="/app/playstore_images/launcher_icon.png" width="192px" />

# Logcat Reader

A simple app for viewing logs on an android device.

<a href="https://f-droid.org/packages/com.dp.logcatapp/" target="_blank">
<img src="https://f-droid.org/badge/get-it-on.png" alt="Get it on F-Droid" height="80"/></a>
<a href='https://play.google.com/store/apps/details?id=com.dp.logcatapp'><img alt='Get it on Google Play' src='https://play.google.com/intl/en_us/badges/images/generic/en_badge_web_generic.png' height="80"/></a>

## Features

* Nice UI (open an issue if you disagree :P)
* Record, save, share or export `logcat` logs
* Filter logs by app (or package name), tag, message, priority, pid, tid, date, time, etc.
    * Message, tag, and package name support regex
* Robust search functionality with highlighting and regex support
* Various display options (compact mode, for example)

## Screenshots

<img src="/app/playstore_images/screenshots/dark_mode.png" width="300px" /> <img src="/app/playstore_images/screenshots/light_mode.png" width="300px" />
<img src="/app/playstore_images/screenshots/search.png" width="300px" /> <img src="/app/playstore_images/screenshots/compact_view.png" width="300px" />

## Pre-requisite

Use ADB to grant `android.permission.READ_LOGS` to Logcat Reader.

```sh
adb shell "pm grant com.dp.logcatapp android.permission.READ_LOGS && am force-stop com.dp.logcatapp"
```

Recent Android releases (16+) ask once per install with the system dialog *"Allow … to access all
device logs?"*. On a rooted device Logcat Reader answers that dialog itself: it runs
`pm grant … READ_LOGS` plus `appops set … READ_LOGS allow` and, if the dialog is still shown, taps
*Allow* through `uiautomator dump` + `input tap` (the one-time decision is remembered in
`log_access_prompt_handled`). The attempt is retried on later launches until root is available.

## MCP server (AI log access)

Logcat Reader can expose the live logcat buffer to AI tools through a built-in
[MCP](https://modelcontextprotocol.io) server, so an agent on your machine can read, search and
wait for new logs without you copying anything.

* **Loopback by default** – the server listens on `127.0.0.1` only. Turn on *Allow LAN access* in
  *Settings → MCP server* if a device on the same network should connect.
* **Configurable port** – default `8765`, tap *MCP server port* to change it. The MCP endpoint is
  `http://127.0.0.1:<port>/mcp`, a small browser UI lives at `http://127.0.0.1:<port>/`, and
  `GET /health` returns server/session stats.
* **Background keep-alive + floating logs** – a single transparent 1×1 pixel overlay window keeps
  the process alive in the background so the logcat session and the MCP server are not killed.
  Toggle it in *Settings → MCP server*; the collapsed overlay is invisible and never takes touches.
  The keep-alive notification has a *Show logs* action, and *Settings → MCP server → Show floating
  logs* does the same: the overlay expands into a translucent panel with the live log stream, a
  drag handle and a *Collapse* button that shrinks it back to the 1×1 window.
  When the *Display over other apps* permission is missing, a rooted device grants it automatically
  with `su -c appops set com.dp.logcatapp SYSTEM_ALERT_WINDOW allow`, so the system prompt does not
  have to be accepted again; otherwise the settings screen is opened once.
* **How to connect** – the same section has a *How to connect* row with the current port and the
  exact `adb forward` command, so the address never has to be guessed.

### Connecting from a PC (local connection / `adb forward`)

The MCP server runs on the phone. From a computer with USB debugging enabled, forward a local port
to it and point your MCP client at `http://127.0.0.1:<port>/mcp`:

```sh
adb forward tcp:8765 tcp:8765
curl http://127.0.0.1:8765/health
```

Example MCP client configuration (Claude Desktop / Cursor style):

```json
{
  "mcpServers": {
    "logcatreader": {
      "url": "http://127.0.0.1:8765/mcp"
    }
  }
}
```

When the client speaks stdio instead of streamable HTTP, wrap the endpoint with
[`mcp-remote`](https://www.npmjs.com/package/mcp-remote):

```json
{
  "mcpServers": {
    "logcatreader": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "http://127.0.0.1:8765/mcp"]
    }
  }
}
```

### Tools

| Tool | Description |
| --- | --- |
| `get_logs` | Read buffered logs (filters: priority, tag, package, pid, uid, date/time range, limit, `format=json`, `detail=brief`). |
| `search_logs` | Search logs with optional regex and the same filters. |
| `get_log_stats` | Buffer size, error count, per-priority counts, top tags, session state, port/clients. |
| `get_session_status` | Start/pause/stop the logcat session and query its state. |
| `clear_logs` | Clear the logcat buffers. |
| `wait_for_logs` | Block until logs newer than `since_seq` arrive (or the timeout elapses). |
| `get_device_info` | Manufacturer, model, Android version, SDK, ABIs. |
| `get_packages` | Find packages installed on the device. |

`GET /mcp` with `Accept: text/event-stream` streams matching logs as server-sent events.

> **Security note:** with *Allow LAN access* enabled any device on the same network can read your
> logs. Keep it off unless you need it, and prefer the `adb forward` loopback connection.

## Contributing

Pull requests are welcome! Please
use [Square's code style](https://github.com/square/java-code-styles) for formatting. 🙏
