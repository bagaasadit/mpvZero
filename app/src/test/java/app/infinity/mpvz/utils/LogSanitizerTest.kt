/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSanitizerTest {

  @Test
  fun redactUrlForLogMasksUserInfoAndSensitiveQueryParamsWhileKeepingBenignParams() {
    val raw =
      "https://alice:s3cr3tPass@sub.example.com/search?lang=en&api_key=abc123&token=tok999&season=1&sig=deadbeef#frag"
    val sanitized = LogSanitizer.redactUrlForLog(raw)

    assertFalse(sanitized.contains("alice"))
    assertFalse(sanitized.contains("s3cr3tPass"))
    assertFalse(sanitized.contains("abc123"))
    assertFalse(sanitized.contains("tok999"))
    assertFalse(sanitized.contains("deadbeef"))
    assertTrue(sanitized.startsWith("https://REDACTED@sub.example.com/search"))
    assertTrue(sanitized.contains("lang=en"))
    assertTrue(sanitized.contains("season=1"))
    assertTrue(sanitized.contains("api_key=REDACTED"))
    assertTrue(sanitized.contains("token=REDACTED"))
    assertTrue(sanitized.contains("sig=REDACTED"))
  }

  @Test
  fun redactSensitiveTextMasksHeadersBearerTokensJsonSecretsAndInlineUrls() {
    val raw =
      """
      Request failed for https://media.example.com/api?key=wyzieSecretKey&q=test
      Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig
      Cookie: session=superSecretSession; theme=dark
      X-Api-Key: subdl-secret-key
      Proxy-Authorization: Basic dXNlcjpwYXNz
      {"api_key": "jsonSecret", "password": "pw123", "title": "Big Buck Bunny"}
      Normal diagnostic message stays readable.
      """.trimIndent()

    val sanitized = LogSanitizer.redactSensitiveText(raw)

    assertFalse(sanitized.contains("wyzieSecretKey"))
    assertFalse(sanitized.contains("eyJhbGciOiJIUzI1NiJ9"))
    assertFalse(sanitized.contains("superSecretSession"))
    assertFalse(sanitized.contains("subdl-secret-key"))
    assertFalse(sanitized.contains("dXNlcjpwYXNz"))
    assertFalse(sanitized.contains("jsonSecret"))
    assertFalse(sanitized.contains("pw123"))

    assertTrue(sanitized.contains("q=test"))
    assertTrue(sanitized.contains("key=REDACTED"))
    assertTrue(sanitized.contains("Authorization: REDACTED"))
    assertTrue(sanitized.contains("Cookie: REDACTED"))
    assertTrue(sanitized.contains("X-Api-Key: REDACTED"))
    assertTrue(sanitized.contains(""""api_key": "REDACTED""""))
    assertTrue(sanitized.contains(""""password": "REDACTED""""))
    assertTrue(sanitized.contains("Big Buck Bunny"))
    assertTrue(sanitized.contains("Normal diagnostic message stays readable."))
    assertEquals("", LogSanitizer.redactSensitiveText(""))
  }
}
