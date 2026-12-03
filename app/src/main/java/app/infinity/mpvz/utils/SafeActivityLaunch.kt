/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.utils

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher

private const val TAG = "SafeActivityLaunch"
private val mainHandler = Handler(Looper.getMainLooper())

fun Context.startActivitySafely(
  intent: Intent,
  fallbackToast: String = "No compatible app found to open this",
): Boolean =
  runCatching {
    val launchIntent =
      if (this !is Activity) {
        Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      } else {
        intent
      }
    startActivity(launchIntent)
  }.onFailure { error ->
    Log.w(TAG, "Unable to launch activity for intent action=${intent.action}", error)
    showMainToast(fallbackToast)
  }.isSuccess

fun Context.openUrlSafely(url: String): Boolean {
  val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
  return startActivitySafely(
    intent = Intent(Intent.ACTION_VIEW, uri),
    fallbackToast = "No browser or app available to open link",
  )
}

fun <I> ActivityResultLauncher<I>.launchSafely(
  input: I,
  context: Context,
  fallbackToast: String = "No file picker available on this device",
): Boolean =
  runCatching {
    launch(input)
  }.onFailure { error ->
    Log.w(TAG, "Unable to launch activity result picker", error)
    context.showMainToast(fallbackToast)
  }.isSuccess

private fun Context.showMainToast(message: String) {
  val appContext = applicationContext ?: this
  if (Looper.myLooper() == Looper.getMainLooper()) {
    Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
  } else {
    mainHandler.post {
      Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
    }
  }
}
