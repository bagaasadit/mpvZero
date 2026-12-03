/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.preferences

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Xml
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.database.MpvInfinityDatabase
import app.infinity.mpvz.preferences.preference.PreferenceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlSerializer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsManager(
  private val context: Context,
  private val preferenceStore: PreferenceStore,
  private val database: MpvInfinityDatabase,
) {
  companion object {
    private const val TAG_ROOT = "mpvzeroSettings"
    private const val LEGACY_TAG_ROOT = "Mpv∞Settings"
    private const val TAG_PREFERENCES = "preferences"
    private const val TAG_PREFERENCE = "preference"
    private const val TAG_DATABASE = "database"
    private const val TAG_NETWORK_CONNECTIONS = "networkConnections"
    private const val TAG_NETWORK_CONNECTION = "networkConnection"

    private const val ATTR_KEY = "key"
    private const val ATTR_TYPE = "type"
    private const val ATTR_VALUE = "value"
    private const val ATTR_EXPORT_DATE = "exportDate"
    private const val ATTR_VERSION = "version"

    private const val TYPE_STRING = "string"
    private const val TYPE_INT = "int"
    private const val TYPE_LONG = "long"
    private const val TYPE_FLOAT = "float"
    private const val TYPE_BOOLEAN = "boolean"
    private const val TYPE_STRING_SET = "stringSet"
    private const val STRING_SET_SEPARATOR = "|||"
    private const val MAX_IMPORT_BYTES = 4 * 1024 * 1024
    private const val MAX_IMPORT_ENTRIES = 2000

    private val EXPORT_EXCLUDED_KEYS =
      setOf(
        BrowserPreferences.ONBOARDING_COMPLETED_KEY,
        "betaseries_api_key",
        "jimaku_api_key",
        "subdl_api_key",
        "subsource_api_key",
        "subs_ro_api_key",
        "subx_api_key",
        "wyzie_api_key",
      )

    private val IMPORT_BLOCKED_KEYS =
      EXPORT_EXCLUDED_KEYS +
        setOf(
          "mpv.conf",
          "input.conf",
          "mpv_conf_overrides",
          "enable_lua_scripts",
          "selected_lua_scripts",
          "mpv_conf_storage_location_uri",
        )

    internal fun isExportAllowedKey(key: String): Boolean {
      val trimmed = key.trim()
      if (trimmed.isEmpty()) return false
      if (trimmed in EXPORT_EXCLUDED_KEYS) return false
      return !trimmed.lowercase(Locale.ROOT).endsWith("_api_key")
    }

    internal fun isImportAllowedKey(key: String): Boolean {
      val trimmed = key.trim()
      if (trimmed.isEmpty()) return false
      if (trimmed in IMPORT_BLOCKED_KEYS) return false
      return !trimmed.lowercase(Locale.ROOT).endsWith("_api_key")
    }
  }

  suspend fun exportSettings(outputUri: Uri): Result<ExportStats> =
    withContext(Dispatchers.IO) {
      try {
        context.contentResolver.openOutputStream(outputUri)?.use { outputStream ->
          val stats = writeSettingsToXml(outputStream)
          Result.success(stats)
        } ?: Result.failure(Exception("Failed to open output stream"))
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun importSettings(inputUri: Uri): Result<ImportStats> =
    withContext(Dispatchers.IO) {
      try {
        context.contentResolver.openInputStream(inputUri)?.use { inputStream ->
          val stats = readSettingsFromXml(inputStream)
          Result.success(stats)
        } ?: Result.failure(Exception("Failed to open input stream"))
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  private suspend fun writeSettingsToXml(outputStream: OutputStream): ExportStats {
    val serializer: XmlSerializer = Xml.newSerializer()
    serializer.setOutput(outputStream, "UTF-8")
    serializer.startDocument("UTF-8", true)
    serializer.setFeature("http://xmlpull.org/v1/doc/features.html#indent-output", true)

    serializer.startTag(null, TAG_ROOT)
    serializer.attribute(
      null,
      ATTR_VERSION,
      BuildConfig.VERSION_NAME,
    )
    serializer.attribute(
      null,
      ATTR_EXPORT_DATE,
      SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()),
    )

    var exportedCount = 0
    val exportedKeys = mutableListOf<String>()

    serializer.startTag(null, TAG_PREFERENCES)
    val allPreferences = preferenceStore.getAll()
    for ((key, value) in allPreferences) {
      if (isExportAllowedKey(key) && value != null) {
        writePreference(serializer, key, value)
        exportedCount++
        exportedKeys.add("pref:$key")
      }
    }
    serializer.endTag(null, TAG_PREFERENCES)

    serializer.endTag(null, TAG_ROOT)
    serializer.endDocument()
    serializer.flush()

    return ExportStats(
      totalExported = exportedCount,
      exportedKeys = exportedKeys,
    )
  }

  private fun sanitizeXmlValue(value: String): String =
    value.filter { c ->
      c.code == 0x9 ||
        c.code == 0xA ||
        c.code == 0xD ||
        (c.code in 0x20..0xD7FF) ||
        (c.code in 0xE000..0xFFFD)
    }

  private fun writePreference(
    serializer: XmlSerializer,
    key: String,
    value: Any,
  ) {
    serializer.startTag(null, TAG_PREFERENCE)
    serializer.attribute(null, ATTR_KEY, key)

    when (value) {
      is String -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_STRING)
        serializer.attribute(null, ATTR_VALUE, sanitizeXmlValue(value))
      }
      is Int -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_INT)
        serializer.attribute(null, ATTR_VALUE, value.toString())
      }
      is Long -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_LONG)
        serializer.attribute(null, ATTR_VALUE, value.toString())
      }
      is Float -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_FLOAT)
        serializer.attribute(null, ATTR_VALUE, value.toString())
      }
      is Boolean -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_BOOLEAN)
        serializer.attribute(null, ATTR_VALUE, value.toString())
      }
      is Set<*> -> {
        @Suppress("UNCHECKED_CAST")
        val stringSet = value as? Set<String>
        if (stringSet != null) {
          serializer.attribute(null, ATTR_TYPE, TYPE_STRING_SET)
          val sanitizedSet = stringSet.map { sanitizeXmlValue(it) }
          serializer.attribute(null, ATTR_VALUE, sanitizedSet.joinToString(STRING_SET_SEPARATOR))
        }
      }
    }

    serializer.endTag(null, TAG_PREFERENCE)
  }


  private suspend fun readSettingsFromXml(inputStream: InputStream): ImportStats {
    val xmlBytes = readBoundedBytes(inputStream, MAX_IMPORT_BYTES)
    val parser: XmlPullParser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    runCatching { parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    val sharedPrefs =
      context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
    val editor = sharedPrefs.edit()
    val stats = ImportStats()
    var eventType = parser.eventType

    while (eventType != XmlPullParser.END_DOCUMENT) {
      when (eventType) {
        XmlPullParser.START_TAG -> {
          when (parser.name) {
            TAG_ROOT, LEGACY_TAG_ROOT -> {
              val version = parser.getAttributeValue(null, ATTR_VERSION)
              stats.version = version ?: "unknown"
            }
            TAG_PREFERENCE -> {
              val key = parser.getAttributeValue(null, ATTR_KEY)
              if (key != null && isImportAllowedKey(key)) {
                if (stats.imported >= MAX_IMPORT_ENTRIES) {
                  throw IOException("Settings file exceeds maximum entry limit")
                }
                try {
                  if (readPreference(parser, editor)) {
                    stats.imported++
                  }
                } catch (e: Exception) {
                  stats.failed++
                  stats.errors.add("Failed to import preference: ${e.message}")
                }
              }
            }
          }
        }
      }
      eventType = parser.next()
    }

    editor.apply()
    return stats
  }

  private fun readBoundedBytes(
    inputStream: InputStream,
    maxBytes: Int,
  ): ByteArray {
    val buffer = ByteArray(8 * 1024)
    val output = ByteArrayOutputStream()
    var total = 0
    while (true) {
      val read = inputStream.read(buffer)
      if (read == -1) break
      total += read
      if (total > maxBytes) {
        throw IOException("Settings file exceeds maximum size of ${maxBytes / (1024 * 1024)} MB")
      }
      output.write(buffer, 0, read)
    }
    return output.toByteArray()
  }

  private fun readPreference(
    parser: XmlPullParser,
    editor: SharedPreferences.Editor,
  ): Boolean {
    val key = parser.getAttributeValue(null, ATTR_KEY) ?: return false
    if (!isImportAllowedKey(key)) return false
    val type = parser.getAttributeValue(null, ATTR_TYPE) ?: return false
    val valueStr = parser.getAttributeValue(null, ATTR_VALUE) ?: return false

    when (type) {
      TYPE_STRING -> editor.putString(key, valueStr)
      TYPE_INT -> editor.putInt(key, valueStr.toIntOrNull() ?: 0)
      TYPE_LONG -> editor.putLong(key, valueStr.toLongOrNull() ?: 0L)
      TYPE_FLOAT -> editor.putFloat(key, valueStr.toFloatOrNull() ?: 0f)
      TYPE_BOOLEAN -> editor.putBoolean(key, valueStr.toBoolean())
      TYPE_STRING_SET -> {
        val stringSet =
          if (valueStr.isEmpty()) {
            emptySet()
          } else {
            valueStr.split(STRING_SET_SEPARATOR).toSet()
          }
        editor.putStringSet(key, stringSet)
      }
      else -> return false
    }
    return true
  }


  fun getDefaultExportFilename(): String {
    val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
    return "mpvzero_settings_${dateFormat.format(Date())}.xml"
  }

  data class ImportStats(
    var imported: Int = 0,
    var failed: Int = 0,
    var version: String = "unknown",
    val errors: MutableList<String> = mutableListOf(),
  )

  data class ExportStats(
    val totalExported: Int,
    val exportedKeys: List<String>,
  )
}
