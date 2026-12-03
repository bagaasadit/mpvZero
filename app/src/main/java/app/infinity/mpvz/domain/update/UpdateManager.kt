/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.domain.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.network.SharedHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

class UpdateManager(
  private val context: Context,
) {
  private val client =
    SharedHttpClient.derive {
      connectTimeout(20, TimeUnit.SECONDS)
      readTimeout(60, TimeUnit.SECONDS)
      followSslRedirects(false)
    }
  private val json = Json { ignoreUnknownKeys = true }

  suspend fun checkForUpdate(
    channel: AppUpdateChannel,
    forceShow: Boolean = false,
  ): Release? {
    // Return null immediately if update checks are disabled for this build.
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return null
    }

    val release =
      getLatestRelease(
        when (channel) {
          AppUpdateChannel.STABLE -> STABLE_RELEASE_URL
          AppUpdateChannel.PREVIEW -> PREVIEW_RELEASE_URL
        },
      )
    if (selectBestApkAsset(release.assets) == null) {
      return null
    }
    val prefs = context.getSharedPreferences("mpvzero_prefs", Context.MODE_PRIVATE)
    val ignoredVersion =
      prefs.getString(ignoredVersionKey(channel), null)
        ?: if (channel == AppUpdateChannel.STABLE) prefs.getString(LEGACY_IGNORED_VERSION_KEY, null) else null

    // If this version was ignored, don't show it unless forced (manual check)
    val isIgnored =
      ignoredVersion == release.tagName ||
        (channel == AppUpdateChannel.STABLE && ignoredVersion == release.tagName.removePrefix("v"))
    if (!forceShow && isIgnored) {
      return null
    }

    val isNewer =
      when (channel) {
        AppUpdateChannel.STABLE -> {
          val currentVersion = BuildConfig.VERSION_NAME.substringBefore('-')
          isNewerVersion(release.tagName.removePrefix("v"), currentVersion)
        }
        AppUpdateChannel.PREVIEW -> {
          val remoteCommitCount = release.commitCount ?: parsePreviewCommitCount(release.tagName)
          remoteCommitCount != null && remoteCommitCount > BuildConfig.GIT_COUNT
        }
      }

    return if (isNewer) {
      release
    } else {
      null
    }
  }

  fun ignoreVersion(
    version: String,
    channel: AppUpdateChannel,
  ) {
    // No-op if update feature is disabled
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return
    }

    val prefs = context.getSharedPreferences("mpvzero_prefs", Context.MODE_PRIVATE)
    prefs
      .edit()
      .putString(ignoredVersionKey(channel), version)
      .apply()
  }

  private suspend fun getLatestRelease(url: String): Release =
    withContext(Dispatchers.IO) {
      if (!isTrustedUpdateUrl(url)) {
        throw IOException("Untrusted update metadata URL")
      }
      val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
      client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IOException("Unexpected code $response")
        val responseBody =
          response.body.use { body ->
            val stream = body.byteStream()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
              val read = stream.read(buffer)
              if (read == -1) break
              total += read
              if (total > MAX_METADATA_BYTES) {
                throw IOException("Update metadata exceeds size limit")
              }
              out.write(buffer, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
          }
        json.decodeFromString<Release>(responseBody)
      }
    }

  private fun isNewerVersion(
    remote: String,
    current: String,
  ): Boolean {
    val rParts = remote.split(".").map { it.toIntOrNull() ?: 0 }
    val cParts = current.split(".").map { it.toIntOrNull() ?: 0 }

    for (i in 0 until maxOf(rParts.size, cParts.size)) {
      val r = rParts.getOrElse(i) { 0 }
      val c = cParts.getOrElse(i) { 0 }
      if (r > c) return true
      if (r < c) return false
    }
    return false
  }

  private fun parsePreviewCommitCount(tagName: String): Int? =
    PREVIEW_TAG_REGEX.find(tagName)?.groupValues?.getOrNull(1)?.toIntOrNull()

  private fun ignoredVersionKey(channel: AppUpdateChannel): String =
    "ignored_version_${channel.name.lowercase()}"

  fun downloadUpdate(release: Release): Flow<Float> {
    // Return completed flow immediately if update feature is disabled
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return flowOf(100f)
    }

    val asset =
      selectBestApkAsset(release.assets)
        ?: throw Exception("No compatible APK asset found")

    val safeName = safeApkName(asset.name)
    val destination = File(apkCacheDir(), safeName)
    return downloadApk(
      url = asset.downloadUrl,
      destination = destination,
      expectedSize = asset.size,
      expectedSha256 = asset.resolvedSha256(release.body),
      requireSha256 = release.isPreview,
    )
  }

  private fun safeApkName(rawName: String): String {
    val base = File(rawName.replace('\\', '/')).name
    if (base.isBlank() || base == "." || base == ".." || base.contains("..") || !base.endsWith(".apk", ignoreCase = true)) {
      throw IOException("Invalid APK asset filename: $rawName")
    }
    return base
  }

  private fun downloadApk(
    url: String,
    destination: File,
    expectedSize: Long,
    expectedSha256: String?,
    requireSha256: Boolean,
  ): Flow<Float> =
    flow {
      if (!isTrustedUpdateUrl(url)) {
        throw IOException("Untrusted APK download URL")
      }
      val expectedHash = expectedSha256?.trim()?.takeIf { it.isNotEmpty() }
      if (requireSha256 && expectedHash == null) {
        throw IOException("Missing required SHA-256 digest for preview APK")
      }

      destination.parentFile?.mkdirs()
      val partFile = File(destination.parentFile, "${destination.name}.part")
      if (partFile.exists()) partFile.delete()

      val request = Request.Builder().url(url).build()
      try {
        client.newCall(request).execute().use { response ->
          if (!response.isSuccessful) throw IOException("Unexpected code $response")

          response.body.use { body ->
            val contentLength = body.contentLength()
            if (contentLength > MAX_APK_BYTES) {
              throw IOException("APK exceeds maximum allowed size")
            }
            val inputStream = body.byteStream()
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytesRead: Long = 0

            FileOutputStream(partFile).use { outputStream ->
              val buffer = ByteArray(8 * 1024)
              var bytesRead: Int
              val effectiveTotal =
                when {
                  contentLength > 0L -> contentLength
                  expectedSize > 0L -> expectedSize
                  else -> -1L
                }

              while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                totalBytesRead += bytesRead
                if (totalBytesRead > MAX_APK_BYTES) {
                  throw IOException("Downloaded APK exceeds maximum allowed size")
                }
                outputStream.write(buffer, 0, bytesRead)
                digest.update(buffer, 0, bytesRead)
                val progress =
                  if (effectiveTotal > 0L) {
                    ((totalBytesRead.toFloat() / effectiveTotal.toFloat()) * 100f).coerceIn(0f, 99.9f)
                  } else {
                    -1f
                  }
                emit(progress)
              }
              outputStream.fd.sync()
            }

            if (totalBytesRead <= 0L) {
              throw IOException("Downloaded APK is empty")
            }
            if (contentLength > 0L && totalBytesRead != contentLength) {
              throw IOException("Incomplete APK download ($totalBytesRead / $contentLength bytes)")
            }
            if (expectedSize > 0L && totalBytesRead != expectedSize) {
              throw IOException("Downloaded APK size mismatch ($totalBytesRead / $expectedSize bytes)")
            }
            if (expectedHash != null) {
              val actualHash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
              if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                throw IOException("APK SHA-256 verification failed")
              }
            }
            if (!verifyApkPackageAndSignature(partFile)) {
              throw IOException("Downloaded APK failed package or signature verification")
            }

            if (destination.exists() && !destination.delete()) {
              throw IOException("Unable to replace existing APK file")
            }
            if (!partFile.renameTo(destination)) {
              throw IOException("Failed to finalize downloaded APK")
            }
            emit(100f)
          }
        }
      } finally {
        if (partFile.exists()) {
          partFile.delete()
        }
      }
    }.flowOn(Dispatchers.IO)

  fun getApkFile(release: Release): File? {
    // Return null if update feature is disabled
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return null
    }

    val asset = selectBestApkAsset(release.assets) ?: return null
    val safeName = runCatching { safeApkName(asset.name) }.getOrNull() ?: return null
    val file = File(apkCacheDir(), safeName)
    if (!file.exists() || !file.isFile) return null
    val length = file.length()
    if (length <= 0L || length > MAX_APK_BYTES || (asset.size > 0L && length != asset.size)) {
      runCatching { file.delete() }
      return null
    }

    val expectedHash = asset.resolvedSha256(release.body)
    if (release.isPreview && expectedHash == null) {
      runCatching { file.delete() }
      return null
    }
    if (expectedHash != null) {
      val actualHash = runCatching { computeFileSha256(file) }.getOrNull()
      if (actualHash == null || !actualHash.equals(expectedHash, ignoreCase = true)) {
        runCatching { file.delete() }
        return null
      }
    }

    if (!verifyApkPackageAndSignature(file)) {
      runCatching { file.delete() }
      return null
    }
    return file
  }

  fun clearCache() {
    // No-op if update feature is disabled
    if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
      return
    }

    runCatching { apkCacheDir().deleteRecursively() }
    listOfNotNull(context.externalCacheDir, context.cacheDir).forEach { dir ->
      dir.listFiles()?.forEach { file ->
        if (file.name.endsWith(".apk") || file.name.endsWith(".apk.part")) {
          file.delete()
        }
      }
    }
  }

  private fun apkCacheDir(): File = File(context.cacheDir, "updates")

  private fun computeFileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(16 * 1024)
    FileInputStream(file).use { input ->
      while (true) {
        val read = input.read(buffer)
        if (read == -1) break
        digest.update(buffer, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
  }

  @Suppress("DEPRECATION")
  private fun verifyApkPackageAndSignature(apkFile: File): Boolean =
    runCatching {
      val flags =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          PackageManager.GET_SIGNING_CERTIFICATES
        } else {
          PackageManager.GET_SIGNATURES
        }
      val pm = context.packageManager
      val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
      if (archiveInfo.packageName != context.packageName) return false

      val installedInfo = pm.getPackageInfo(context.packageName, flags)
      val installedSigners = extractCertificateSha256Set(installedInfo)
      if (installedSigners.isEmpty()) return false
      val archiveSigners = extractCertificateSha256Set(archiveInfo)
      archiveSigners.any { signer -> signer in installedSigners }
    }.getOrDefault(false)

  @Suppress("DEPRECATION")
  private fun extractCertificateSha256Set(packageInfo: PackageInfo): Set<String> {
    val rawSigners =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val signingInfo = packageInfo.signingInfo ?: return emptySet()
        val current = signingInfo.apkContentsSigners
        if (!current.isNullOrEmpty()) current else signingInfo.signingCertificateHistory
      } else {
        packageInfo.signatures
      } ?: return emptySet()

    return rawSigners.mapTo(linkedSetOf()) { signature ->
      MessageDigest
        .getInstance("SHA-256")
        .digest(signature.toByteArray())
        .joinToString("") { "%02x".format(Locale.ROOT, it) }
    }
  }

  companion object {
    private const val STABLE_RELEASE_URL = "https://api.github.com/repos/bagaasadit/mpvZero/releases/latest"
    internal const val PREVIEW_RELEASE_URL = "https://bagaasadit.github.io/mpvZero/latest.json"
    private const val LEGACY_IGNORED_VERSION_KEY = "ignored_version"
    private const val MAX_METADATA_BYTES = 2 * 1024 * 1024
    private const val MAX_APK_BYTES = 512L * 1024 * 1024
    private val PREVIEW_TAG_REGEX = Regex("""(?:preview-)?r(\d+)""", RegexOption.IGNORE_CASE)
    private val SUPPORTED_ARCHITECTURES = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
    private val TRUSTED_UPDATE_HOSTS =
      setOf(
        "github.com",
        "api.github.com",
        "bagaasadit.github.io",
        "raw.githubusercontent.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
      )

    internal fun isTrustedUpdateUrl(rawUrl: String): Boolean {
      val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
      if (!parsed.isHttps) return false
      val host = parsed.host.lowercase(Locale.ROOT)
      return host in TRUSTED_UPDATE_HOSTS || host.endsWith(".githubusercontent.com")
    }

    internal fun selectBestApkAsset(assets: List<Asset>): Asset? {
      val deviceArch = getDeviceArchitecture()
      val compatibleAssets =
        assets.filter { asset ->
          (asset.name.startsWith("mpvZero-", ignoreCase = true) ||
            asset.name.startsWith("Mpv", ignoreCase = true)) &&
            asset.name.endsWith(".apk", ignoreCase = true) &&
            asset.name.matchesApkVariant(BuildConfig.UPDATE_APK_VARIANT)
        }

      val archSpecificApk =
        compatibleAssets.firstOrNull { asset ->
          asset.name.hasAssetToken(deviceArch)
        }
      if (archSpecificApk != null) {
        return archSpecificApk
      }

      val universalApk =
        compatibleAssets.firstOrNull { asset ->
          asset.name.hasAssetToken("universal")
        }
      if (universalApk != null) {
        return universalApk
      }

      // FongMi and No-Vulkan universal assets use the flavor marker instead of "universal".
      return compatibleAssets.firstOrNull { asset ->
        SUPPORTED_ARCHITECTURES.none { architecture -> asset.name.hasAssetToken(architecture) }
      }
    }

    private fun String.matchesApkVariant(variant: String): Boolean {
      val isFongMi = hasAssetToken("fongmi")
      val isNoVulkan = hasAssetToken("no-vulkan")
      return when (variant) {
        "fongmi" -> isFongMi
        "no-vulkan" -> isNoVulkan
        "standard" -> !isFongMi && !isNoVulkan
        else -> false
      }
    }

    private fun String.hasAssetToken(token: String): Boolean =
      Regex(
        pattern = "(?:^|-)${Regex.escape(token)}(?:-|\\.apk$)",
        option = RegexOption.IGNORE_CASE,
      ).containsMatchIn(this)

    private fun getDeviceArchitecture(): String {
      val primaryAbi =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
          Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        } else {
          @Suppress("DEPRECATION")
          Build.CPU_ABI.orEmpty()
        }

      return when (primaryAbi) {
        "arm64-v8a" -> "arm64-v8a"
        "armeabi-v7a" -> "armeabi-v7a"
        "x86" -> "x86"
        "x86_64" -> "x86_64"
        else -> "universal"
      }
    }
  }
}
