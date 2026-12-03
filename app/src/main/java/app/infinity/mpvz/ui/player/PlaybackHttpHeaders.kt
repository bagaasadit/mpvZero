/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.ui.player

import java.net.URI

/** Header parsing and serialization shared by every HTTP playback entry point. */
internal object PlaybackHttpHeaders {
  private val headerNamePattern = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
  private val crossOriginSensitiveHeaders =
    setOf("authorization", "proxy-authorization", "cookie", "x-api-key", "api-key")

  fun fromFlatPairs(values: Array<String>?): Map<String, String> {
    if (values == null) return emptyMap()
    val headers = linkedMapOf<String, String>()
    values.asList().chunked(2).forEach { pair ->
      if (pair.size == 2) put(headers, pair[0], pair[1])
    }
    return headers
  }

  fun merge(vararg sources: Map<String, String>): Map<String, String> {
    val headers = linkedMapOf<String, String>()
    sources.forEach { source -> source.forEach { (name, value) -> put(headers, name, value) } }
    return headers
  }

  fun withDefault(
    headers: Map<String, String>,
    name: String,
    value: String?,
  ): Map<String, String> {
    if (value.isNullOrBlank() || value(headers, name) != null) return headers
    return merge(headers, mapOf(name to value))
  }

  fun value(
    headers: Map<String, String>,
    name: String,
  ): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

  fun filterForTargetOrigin(
    sourceUrl: String?,
    targetUrl: String,
    headers: Map<String, String>,
  ): Map<String, String> {
    if (headers.isEmpty()) return headers
    val sourceOrigin = normalizedHttpOrigin(sourceUrl)
    val targetOrigin = normalizedHttpOrigin(targetUrl)
    if (sourceOrigin != null && sourceOrigin == targetOrigin) return headers
    return headers.filterKeys { key -> key.lowercase() !in crossOriginSensitiveHeaders }
  }

  private fun normalizedHttpOrigin(rawUrl: String?): String? {
    val uri = rawUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    val port =
      when {
        uri.port > 0 -> uri.port
        scheme == "https" -> 443
        else -> 80
      }
    return "$scheme://$host:$port"
  }

  fun userAgent(headers: Map<String, String>): String? = value(headers, "User-Agent")

  fun toMpvHeaderFields(headers: Map<String, String>): String =
    headers.entries
      .filterNot { it.key.equals("User-Agent", ignoreCase = true) }
      .joinToString(",") { (name, value) -> formatMpvListEntry("$name: $value") }

  private fun put(
    target: MutableMap<String, String>,
    rawName: String,
    rawValue: String,
  ) {
    val name = rawName.trim()
    val value = rawValue.trim()
    if (!headerNamePattern.matches(name) ||
      value.any { it != '\t' && (it.code < 0x20 || it.code > 0x7e) }
    ) {
      return
    }
    target.keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let { existing -> target.remove(existing) }
    target[name] = value
  }

  private fun formatMpvListEntry(entry: String): String {
    val needsLengthFraming =
      entry.contains(',') ||
        entry.startsWith('%') ||
        entry.firstOrNull()?.isWhitespace() == true ||
        entry.lastOrNull()?.isWhitespace() == true
    return if (needsLengthFraming) {
      val byteLen = entry.toByteArray(Charsets.UTF_8).size
      "%$byteLen%$entry"
    } else {
      entry
    }
  }
}
