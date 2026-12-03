/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.utils

/** Redacts credentials, tokens, cookies, and API keys before URLs or diagnostics leave memory. */
object LogSanitizer {
  private val urlUserInfoPattern = Regex("""(https?://)[^/@\s"'<>]+@""", RegexOption.IGNORE_CASE)
  private val sensitiveQueryParamPattern =
    Regex(
      """([?&](?:api_?key|apikey|key|token|access_token|auth|authorization|sig|signature|password|pass|passwd|secret|session(?:_id)?|cookie|jwt|bearer|x-api-key|credential)=)[^&#\s"'<>]*""",
      RegexOption.IGNORE_CASE,
    )
  private val headerLinePattern =
    Regex(
      """(?im)(^\s*(?:authorization|proxy-authorization|cookie|set-cookie|x-api-key|api-key)\s*:\s*).+$""",
    )
  private val jsonSecretPattern =
    Regex(
      """(?i)("(?:authorization|proxy-authorization|cookie|set-cookie|x-api-key|api-key|api_?key|apikey|token|access_token|password|passwd|secret|credential)"\s*:\s*")[^"]*(")""",
    )
  private val bearerOrBasicPattern =
    Regex(
      """(?i)\b(Bearer|Basic)\s+[A-Za-z0-9\-._~+/=]{6,}""",
    )
  private val httpUrlPattern =
    Regex(
      """https?://[^\s"'<>]+""",
      RegexOption.IGNORE_CASE,
    )

  fun redactUrlForLog(rawUrl: String): String {
    if (rawUrl.isBlank()) return rawUrl
    var redacted = urlUserInfoPattern.replace(rawUrl, "$1REDACTED@")
    redacted = sensitiveQueryParamPattern.replace(redacted, "$1REDACTED")
    return redacted
  }

  fun redactSensitiveText(raw: String): String {
    if (raw.isBlank()) return raw
    var sanitized = httpUrlPattern.replace(raw) { match -> redactUrlForLog(match.value) }
    sanitized = sensitiveQueryParamPattern.replace(sanitized, "$1REDACTED")
    sanitized = headerLinePattern.replace(sanitized, "$1REDACTED")
    sanitized = jsonSecretPattern.replace(sanitized) { match -> "${match.groupValues[1]}REDACTED${match.groupValues[2]}" }
    sanitized = bearerOrBasicPattern.replace(sanitized) { match -> "${match.groupValues[1]} REDACTED" }
    return sanitized
  }
}
