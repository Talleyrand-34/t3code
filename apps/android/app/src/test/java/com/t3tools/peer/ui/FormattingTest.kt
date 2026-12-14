package com.t3tools.peer.ui

import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class FormattingTest {
  private val defaultZone = TimeZone.getDefault()
  private val defaultLocale = Locale.getDefault()

  @Before
  fun pinTheZoneAndTheLocale() {
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    Locale.setDefault(Locale.ENGLISH)
  }

  @After
  fun restoreTheZoneAndTheLocale() {
    TimeZone.setDefault(defaultZone)
    Locale.setDefault(defaultLocale)
  }

  @Test
  fun `a thread touched a moment ago says so`() {
    assertEquals("now", relativeTime("2026-11-29T09:00:00Z", Instant.parse("2026-11-29T09:00:30Z")))
  }

  @Test
  fun `a thread touched a minute ago says how long ago`() {
    assertEquals("5m", relativeTime("2026-11-29T09:00:00Z", Instant.parse("2026-11-29T09:05:00Z")))
  }

  @Test
  fun `a thread touched an hour ago says how long ago`() {
    assertEquals("3h", relativeTime("2026-11-29T09:00:00Z", Instant.parse("2026-11-29T12:00:00Z")))
  }

  @Test
  fun `a thread touched a few days ago says how long ago`() {
    assertEquals("4d", relativeTime("2026-11-25T09:00:00Z", Instant.parse("2026-11-29T09:00:00Z")))
  }

  @Test
  fun `a thread touched long ago says the day it was touched`() {
    assertEquals("20 Nov", relativeTime("2026-11-20T09:00:00Z", Instant.parse("2026-11-29T09:00:00Z")))
  }

  @Test
  fun `a thread touched long ago says the day it was touched, even across midnight`() {
    assertEquals("20 Nov", relativeTime("2026-11-20T23:30:00Z", Instant.parse("2026-11-29T09:00:00Z")))
  }

  @Test
  fun `a timestamp the app cannot read shows nothing`() {
    assertEquals("", relativeTime("not a timestamp", Instant.parse("2026-11-29T09:00:00Z")))
  }

  @Test
  fun `the clock under a message reads the local time`() {
    assertEquals("9:00 AM", clockTime("2026-11-29T09:00:00Z"))
  }
}
