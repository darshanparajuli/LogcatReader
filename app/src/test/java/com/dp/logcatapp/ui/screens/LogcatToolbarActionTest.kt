package com.dp.logcatapp.ui.screens

import com.dp.logcatapp.ui.screens.LogcatToolbarAction.Clear
import com.dp.logcatapp.ui.screens.LogcatToolbarAction.Companion.MAX_PINNED
import com.dp.logcatapp.ui.screens.LogcatToolbarAction.PauseResume
import com.dp.logcatapp.ui.screens.LogcatToolbarAction.Record
import com.dp.logcatapp.ui.screens.LogcatToolbarAction.Search
import com.dp.logcatapp.util.SettingsPrefKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Unit and property-based tests for [parseToolbarActions] and [serializeToolbarActions].
 *
 * These are pure JVM functions with no Android dependencies, so they run in the local unit test
 * source set. Because the project only depends on plain JUnit 4 (no kotest-property / jqwik), the
 * "property" tests are implemented as randomized/exhaustive example-based checks driven by a
 * seeded [Random] for reproducibility.
 */
class LogcatToolbarActionTest {

  private val allActions = LogcatToolbarAction.entries
  private val knownTokens = allActions.map { it.prefValue }
  private val unknownTokens = listOf("", "   ", "bogus", "settings", "about", "???", "search_x")

  /** Number of randomized iterations per property. */
  private val iterations = 2_000

  /** Fixed seed so failures are reproducible. */
  private fun seededRandom() = Random(0xC0FFEE)

  // ---------------------------------------------------------------------------------------------
  // Property 1: Round-trip stability
  // For any distinct xs with size <= MAX_PINNED,
  //   parseToolbarActions(serializeToolbarActions(xs)) == xs
  // Validates: Requirements 4.7
  // ---------------------------------------------------------------------------------------------
  @Test
  fun property1_roundTripStability() {
    val random = seededRandom()
    repeat(iterations) {
      val xs = randomDistinctActions(random, maxSize = MAX_PINNED)
      val roundTripped = parseToolbarActions(serializeToolbarActions(xs))
      assertEquals(
        "Round-trip must preserve a distinct list of size <= MAX_PINNED. Input=$xs",
        xs,
        roundTripped,
      )
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Property 2: Unknown-token tolerance
  // Parsing never throws and every element is a valid action; interleaving unknown tokens does
  // not change the recognized subsequence.
  // Validates: Requirements 4.1, 4.2
  // ---------------------------------------------------------------------------------------------
  @Test
  fun property2_unknownTokenTolerance() {
    val random = seededRandom()
    repeat(iterations) {
      // Build a random sequence of known + unknown tokens.
      val tokens = randomTokens(random, includeUnknown = true)
      val raw = tokens.joinToString(",")

      // Parsing must never throw and every element is a valid action.
      val parsed = parseToolbarActions(raw)
      parsed.forEach { action ->
        assertTrue("Parsed element must be a valid action: $action", action in allActions)
      }

      // Interleaving unknown tokens must not change the recognized subsequence.
      // The expected recognized subsequence is the same tokens with unknowns removed.
      val knownOnly = tokens.filter { it.trim() in knownTokens }
      val parsedFromKnownOnly = parseToolbarActions(knownOnly.joinToString(","))
      assertEquals(
        "Unknown tokens must not alter the recognized subsequence. raw=$raw",
        parsedFromKnownOnly,
        parsed,
      )
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Property 3: Cap enforcement
  // parseToolbarActions(raw).size <= MAX_PINNED
  // Validates: Requirements 4.4
  // ---------------------------------------------------------------------------------------------
  @Test
  fun property3_capEnforcement() {
    val random = seededRandom()
    repeat(iterations) {
      val raw = randomTokens(random, includeUnknown = true).joinToString(",")
      val parsed = parseToolbarActions(raw)
      assertTrue(
        "Result size must be <= MAX_PINNED ($MAX_PINNED) but was ${parsed.size}. raw=$raw",
        parsed.size <= MAX_PINNED,
      )
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Property 4: Order preservation
  // Result order equals first-seen order of recognized, non-duplicate tokens (capped).
  // Validates: Requirements 3.5, 4.5
  // ---------------------------------------------------------------------------------------------
  @Test
  fun property4_orderPreservation() {
    val random = seededRandom()
    repeat(iterations) {
      val tokens = randomTokens(random, includeUnknown = true)
      val raw = tokens.joinToString(",")
      val parsed = parseToolbarActions(raw)

      // Reference: recognized, de-duplicated (first-seen), capped to MAX_PINNED.
      val expected = tokens
        .map { it.trim() }
        .mapNotNull { LogcatToolbarAction.fromPrefValue(it) }
        .distinct()
        .take(MAX_PINNED)

      assertEquals(
        "Result must equal first-seen order of recognized non-duplicate tokens. raw=$raw",
        expected,
        parsed,
      )
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Property 5: Distinctness
  // Result contains no duplicates.
  // Validates: Requirements 4.3
  // ---------------------------------------------------------------------------------------------
  @Test
  fun property5_distinctness() {
    val random = seededRandom()
    repeat(iterations) {
      val raw = randomTokens(random, includeUnknown = true).joinToString(",")
      val parsed = parseToolbarActions(raw)
      assertEquals(
        "Result must contain no duplicates. parsed=$parsed",
        parsed.size,
        parsed.toSet().size,
      )
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Property 6: Default fidelity
  // parseToolbarActions(Default.TOOLBAR_ACTIONS) == [Search, PauseResume, Record]
  // Validates: Requirements 4.6
  // ---------------------------------------------------------------------------------------------
  @Test
  fun property6_defaultFidelity() {
    assertEquals(
      listOf(Search, PauseResume, Record),
      parseToolbarActions(SettingsPrefKeys.Appearance.Default.TOOLBAR_ACTIONS),
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Example-based edge cases
  // Validates: Requirements 3.2, 4.8, 4.9
  // ---------------------------------------------------------------------------------------------
  @Test
  fun emptyString_returnsEmptyList() {
    assertEquals(emptyList<LogcatToolbarAction>(), parseToolbarActions(""))
  }

  @Test
  fun null_returnsDefaultList() {
    assertEquals(listOf(Search, PauseResume, Record), parseToolbarActions(null))
  }

  @Test
  fun whitespaceOnly_returnsEmptyList() {
    assertEquals(emptyList<LogcatToolbarAction>(), parseToolbarActions("   "))
    assertEquals(emptyList<LogcatToolbarAction>(), parseToolbarActions(" , , \t , "))
  }

  @Test
  fun allUnknown_returnsEmptyList() {
    assertEquals(emptyList<LogcatToolbarAction>(), parseToolbarActions("foo,bar,settings,about"))
  }

  @Test
  fun serializeEmptyList_returnsEmptyString() {
    assertEquals("", serializeToolbarActions(emptyList()))
  }

  // ---------------------------------------------------------------------------------------------
  // A few explicit examples of the higher-level behaviors, for readability.
  // ---------------------------------------------------------------------------------------------
  @Test
  fun duplicatesAreDroppedKeepingFirstOccurrence() {
    assertEquals(
      listOf(Search, PauseResume),
      parseToolbarActions("search,pause_resume,search,pause_resume"),
    )
  }

  @Test
  fun tokensAreTrimmedBeforeMatching() {
    assertEquals(
      listOf(Search, Record),
      parseToolbarActions("  search  , \trecord\t "),
    )
  }

  @Test
  fun excessTokensAreTruncatedToCap() {
    // 5 distinct known actions -> capped to MAX_PINNED (4), keeping the first 4.
    assertEquals(
      listOf(Search, PauseResume, Record, Clear),
      parseToolbarActions("search,pause_resume,record,clear,filters"),
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Generators
  // ---------------------------------------------------------------------------------------------

  /** Returns a random list of distinct actions with size in `0..maxSize`. */
  private fun randomDistinctActions(random: Random, maxSize: Int): List<LogcatToolbarAction> {
    val size = random.nextInt(maxSize + 1)
    return allActions.shuffled(random).take(size)
  }

  /**
   * Returns a random list of raw tokens (0..12 tokens). When [includeUnknown] is true, tokens are
   * drawn from both known prefValues and a pool of unknown/blank tokens; duplicates are allowed.
   */
  private fun randomTokens(random: Random, includeUnknown: Boolean): List<String> {
    val pool = if (includeUnknown) knownTokens + unknownTokens else knownTokens
    val count = random.nextInt(13)
    return List(count) { pool[random.nextInt(pool.size)] }
  }
}
