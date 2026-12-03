/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.network

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class BoundedHttpBodyTest {

  private fun unknownLengthBody(bytes: ByteArray): ResponseBody =
    object : ResponseBody() {
      override fun contentType(): MediaType = "application/json; charset=utf-8".toMediaType()

      override fun contentLength(): Long = -1L

      override fun source(): BufferedSource = Buffer().write(bytes)
    }

  @Test
  fun readBytesAndTextSucceedAtOrBelowCap() {
    val payload = "{\"ok\":true}".toByteArray(Charsets.UTF_8)
    assertArrayEquals(payload, payload.toResponseBody().readBytesBounded(payload.size.toLong()))
    assertEquals("{\"ok\":true}", payload.toResponseBody("application/json; charset=utf-8".toMediaType()).readTextBounded(64L))
  }

  @Test
  fun readBytesRejectsDeclaredContentLengthAboveCap() {
    val payload = ByteArray(128) { 'x'.code.toByte() }
    try {
      payload.toResponseBody().readBytesBounded(64L)
      fail("Expected IOException when Content-Length exceeds cap")
    } catch (_: IOException) {
      // Expected
    }
  }

  @Test
  fun readTextRejectsUnknownLengthStreamAboveCap() {
    val payload = ByteArray(2048) { 'a'.code.toByte() }
    try {
      unknownLengthBody(payload).readTextBounded(1024L)
      fail("Expected IOException when unknown-length stream exceeds cap")
    } catch (_: IOException) {
      // Expected
    }
  }
}
