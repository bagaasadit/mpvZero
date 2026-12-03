/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSecurityPolicyTest {

  @Test
  fun previewReleaseUrlTargetsGitHubPagesManifest() {
    assertEquals(
      "https://bagaasadit.github.io/mpvZero/latest.json",
      UpdateManager.PREVIEW_RELEASE_URL,
    )
    assertTrue(UpdateManager.isTrustedUpdateUrl(UpdateManager.PREVIEW_RELEASE_URL))
  }

  @Test
  fun isTrustedUpdateUrlAllowsOnlyOfficialHttpsHosts() {
    assertTrue(UpdateManager.isTrustedUpdateUrl("https://api.github.com/repos/bagaasadit/mpvZero/releases/latest"))
    assertTrue(UpdateManager.isTrustedUpdateUrl("https://github.com/bagaasadit/mpvZero/releases/download/v1.0.0/mpvZero-arm64-v8a-v1.0.0.apk"))
    assertTrue(UpdateManager.isTrustedUpdateUrl("https://objects.githubusercontent.com/github-production-release-asset/foo.apk"))
    assertTrue(UpdateManager.isTrustedUpdateUrl("https://bagaasadit.github.io/mpvZero/downloads/mpvZero.apk"))

    assertFalse(UpdateManager.isTrustedUpdateUrl("http://github.com/bagaasadit/mpvZero/releases"))
    assertFalse(UpdateManager.isTrustedUpdateUrl("http://bagaasadit.github.io/mpvZero/latest.json"))
    assertFalse(UpdateManager.isTrustedUpdateUrl("https://evil-github.com/mpvZero.apk"))
    assertFalse(UpdateManager.isTrustedUpdateUrl("https://github.com.attacker.tld/mpvZero.apk"))
    assertFalse(UpdateManager.isTrustedUpdateUrl("ftp://github.com/mpvZero.apk"))
    assertFalse(UpdateManager.isTrustedUpdateUrl(""))
  }

  @Test
  fun resolvedSha256SupportsDirectDigestAndReleaseBodyChecksums() {
    val hash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    val directAsset =
      Asset(
        downloadUrl = "https://github.com/bagaasadit/mpvZero/releases/download/v1.0.0/a.apk",
        name = "a.apk",
        size = 100L,
        contentType = "application/vnd.android.package-archive",
        sha256 = hash.uppercase(),
      )
    assertEquals(hash, directAsset.resolvedSha256())

    val digestAsset =
      Asset(
        downloadUrl = "https://github.com/bagaasadit/mpvZero/releases/download/v1.0.0/b.apk",
        name = "b.apk",
        size = 100L,
        contentType = "application/vnd.android.package-archive",
        digest = "sha256:$hash",
      )
    assertEquals(hash, digestAsset.resolvedSha256())

    val bodyAsset =
      Asset(
        downloadUrl = "https://github.com/bagaasadit/mpvZero/releases/download/v1.0.0/mpvZero-arm64-v8a-v1.0.0.apk",
        name = "mpvZero-arm64-v8a-v1.0.0.apk",
        size = 100L,
        contentType = "application/vnd.android.package-archive",
      )
    val releaseBody =
      """
      ## 1.0.0

      ```text
      ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff  mpvZero-universal-v1.0.0.apk
      $hash  mpvZero-arm64-v8a-v1.0.0.apk
      ```
      """.trimIndent()
    assertEquals(hash, bodyAsset.resolvedSha256(releaseBody))

    val invalidHashAsset = bodyAsset.copy(sha256 = "not-a-sha256", digest = "md5:1234")
    assertNull(invalidHashAsset.resolvedSha256("no checksums here"))
  }
}
