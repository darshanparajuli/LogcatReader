package com.dp.logcatapp.ui.screens

import androidx.annotation.StringRes
import com.dp.logcatapp.R
import com.dp.logcatapp.util.SettingsPrefKeys

/**
 * The single source of truth for the set of customizable Device Logs toolbar actions.
 *
 * Each entry carries a stable [prefValue] string used for persistence and a [labelRes] used for
 * rendering. Ordinals are never persisted, so the enum may be reordered without affecting stored
 * preferences.
 *
 * [Settings][com.dp.logcatapp.ui.screens] and About are deliberately NOT members: they always
 * render in the overflow menu regardless of the preference, which guarantees the overflow button
 * always has content.
 */
enum class LogcatToolbarAction(
  val prefValue: String,
  @StringRes val labelRes: Int,
) {
  Search("search", R.string.search),
  PauseResume("pause_resume", R.string.pause),
  Record("record", R.string.start_recording),
  Clear("clear", R.string.clear),
  Filters("filters", R.string.filters),
  Save("save", R.string.save),
  SavedLogs("saved_logs", R.string.saved_logs),
  DisplayOptions("display_options", R.string.display_options),
  RestartLogcat("restart_logcat", R.string.restart_logcat);

  companion object {
    /** The maximum number of actions that may be concurrently pinned to the top bar. */
    const val MAX_PINNED = 4

    /**
     * Returns the entry whose [prefValue] equals [value], or `null` if none matches.
     */
    fun fromPrefValue(value: String): LogcatToolbarAction? =
      entries.firstOrNull { it.prefValue == value }
  }
}

/**
 * Serializes an ordered [actions] list into the persisted comma-joined string form.
 *
 * Joins each action's [LogcatToolbarAction.prefValue] with `,` in list order. An empty list
 * yields `""`.
 */
fun serializeToolbarActions(actions: List<LogcatToolbarAction>): String =
  actions.joinToString(separator = ",") { it.prefValue }

/**
 * Parses a persisted string into an ordered, de-duplicated, cap-limited list of actions.
 *
 * The parser is tolerant of malformed input and never throws:
 * - `null` [raw] falls back to [SettingsPrefKeys.Appearance.Default.TOOLBAR_ACTIONS].
 * - The string is split on `,`; each token is trimmed and empty/whitespace-only tokens are dropped.
 * - Tokens are mapped via [LogcatToolbarAction.fromPrefValue]; unknown tokens are dropped.
 * - Duplicates are dropped, keeping the first occurrence.
 * - The result is truncated to [LogcatToolbarAction.MAX_PINNED] as a read-side cap guard.
 *
 * Postconditions: the result contains no duplicates, every element is a valid
 * [LogcatToolbarAction], the relative order of recognized non-duplicate tokens is preserved, and
 * `size <= MAX_PINNED`.
 */
fun parseToolbarActions(raw: String?): List<LogcatToolbarAction> {
  val source = raw ?: SettingsPrefKeys.Appearance.Default.TOOLBAR_ACTIONS

  val result = mutableListOf<LogcatToolbarAction>()
  val seen = mutableSetOf<LogcatToolbarAction>()

  for (token in source.split(",")) {
    val trimmed = token.trim()
    if (trimmed.isEmpty()) continue

    val action = LogcatToolbarAction.fromPrefValue(trimmed) ?: continue
    if (!seen.add(action)) continue

    result.add(action)
    if (result.size == LogcatToolbarAction.MAX_PINNED) break
  }

  return result
}
