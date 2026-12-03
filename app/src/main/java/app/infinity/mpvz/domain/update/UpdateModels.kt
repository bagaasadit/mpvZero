/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.domain.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

enum class AppUpdateChannel {
  STABLE,
  PREVIEW,
  ;

  companion object {
    fun fromStoredValue(value: String?): AppUpdateChannel =
      entries.firstOrNull { channel -> channel.name.equals(value, ignoreCase = true) } ?: STABLE
  }
}

@Serializable
data class Release(
  @SerialName("tag_name") val tagName: String,
  @SerialName("name") val name: String,
  @SerialName("body") val body: String,
  @SerialName("published_at") val publishedAt: String,
  @SerialName("assets") val assets: List<Asset>,
  @SerialName("channel") val channel: String? = null,
  @SerialName("commit_count") val commitCount: Int? = null,
  @SerialName("commit_sha") val commitSha: String? = null,
) {
  val isPreview: Boolean
    get() = channel.equals("preview", ignoreCase = true) || tagName.startsWith("preview-r")

  val previewBuildNumber: Int?
    get() =
      if (isPreview) {
        commitCount ?: PREVIEW_TAG_REGEX.find(tagName)?.groupValues?.getOrNull(1)?.toIntOrNull()
      } else {
        null
      }

  companion object {
    private val PREVIEW_TAG_REGEX = Regex("""(?:preview-)?r(\d+)""", RegexOption.IGNORE_CASE)
  }
}

@Serializable
data class Asset(
  @SerialName("browser_download_url") val downloadUrl: String,
  @SerialName("name") val name: String,
  @SerialName("size") val size: Long,
  @SerialName("content_type") val contentType: String,
  @SerialName("sha256") val sha256: String? = null,
  @SerialName("digest") val digest: String? = null,
)

private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$", RegexOption.IGNORE_CASE)
private val CHECKSUM_LINE_REGEX = Regex("""^\s*([0-9a-f]{64})\s+\*?([^\s/\\]+)\s*$""", RegexOption.IGNORE_CASE)

fun Asset.resolvedSha256(releaseBody: String? = null): String? {
  val direct = sha256?.trim()?.lowercase(Locale.ROOT)
  if (direct != null && HEX_64_REGEX.matches(direct)) return direct

  val normalizedDigest = digest?.trim()?.removePrefix("sha256:")?.trim()?.lowercase(Locale.ROOT)
  if (normalizedDigest != null && HEX_64_REGEX.matches(normalizedDigest)) return normalizedDigest

  if (!releaseBody.isNullOrBlank()) {
    val assetLeafName = name.substringAfterLast('/').substringAfterLast('\\')
    for (line in releaseBody.lineSequence()) {
      val match = CHECKSUM_LINE_REGEX.matchEntire(line) ?: continue
      val candidateHash = match.groupValues[1].lowercase(Locale.ROOT)
      val candidateName = match.groupValues[2]
      if (candidateName.equals(assetLeafName, ignoreCase = true)) {
        return candidateHash
      }
    }
  }
  return null
}
