/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.network

import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException

internal fun ResponseBody.readBytesBounded(maxBytes: Long): ByteArray {
  val declaredLength = contentLength()
  if (declaredLength > maxBytes) {
    throw IOException("HTTP response exceeds maximum allowed size ($declaredLength > $maxBytes bytes)")
  }
  val output = ByteArrayOutputStream()
  byteStream().use { input ->
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
      val read = input.read(buffer)
      if (read < 0) break
      total += read
      if (total > maxBytes) {
        throw IOException("HTTP response exceeds maximum allowed size ($maxBytes bytes)")
      }
      output.write(buffer, 0, read)
    }
  }
  return output.toByteArray()
}

internal fun ResponseBody.readTextBounded(maxBytes: Long): String {
  val charset = contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
  return readBytesBounded(maxBytes).toString(charset)
}
