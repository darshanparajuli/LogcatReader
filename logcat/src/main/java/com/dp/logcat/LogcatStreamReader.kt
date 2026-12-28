package com.dp.logcat

import com.dp.logcatapp.util.closeQuietly
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader

class LogcatStreamReader(inputStream: InputStream) : Iterator<Log>, Closeable {
  private val reader: BufferedReader = BufferedReader(InputStreamReader(inputStream))
  private val msgBuffer = StringBuilder()
  private var log: Log? = null
  private var id = 0

  override fun hasNext(): Boolean {
    // Prevent reading and parsing the subsequent logs if we've already parsed one but have not
    // consumed it.
    if (log != null) return true
    while (true) {
      val (metadata, msg) = readEntry() ?: return false
      try {
        log = Log.parse(id = id, metadata = metadata, msg = msg)
        id += 1
        return true
      } catch (_: Exception) {
        // Not a log entry, e.g. a message with a blank line followed by a line starting with "[".
        // Skip it: returning false here would tell the caller that there are no more logs.
        // Logger.debug(Logcat::class, "${e.message}: $metadata")
      }
    }
  }

  /** Reads up to the next blank line. Returns null at the end of the stream. */
  private fun readEntry(): Pair<String, String>? {
    msgBuffer.setLength(0)

    var metadata = reader.readLine()?.trim() ?: return null
    while (!metadata.startsWith("[")) {
      metadata = reader.readLine()?.trim() ?: return null
    }

    var msg = reader.readLine() ?: return null
    msgBuffer.append(msg)

    msg = reader.readLine() ?: return null
    while (msg.isNotEmpty()) {
      msgBuffer.append("\n")
        .append(msg)

      msg = reader.readLine() ?: return null
    }

    return metadata to msgBuffer.toString()
  }

  override fun next(): Log {
    val result = log ?: throw NoSuchElementException("did you forget to call hasNext() first?")
    log = null
    return result
  }

  override fun close() {
    reader.closeQuietly()
  }
}