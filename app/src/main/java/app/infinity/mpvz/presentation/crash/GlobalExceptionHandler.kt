/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.infinity.mpvz.presentation.crash

import android.content.Context
import android.content.Intent
import android.util.Log
import kotlin.system.exitProcess

class GlobalExceptionHandler(
  private val context: Context,
  private val activity: Class<*>,
) : Thread.UncaughtExceptionHandler {
  companion object {
    private const val MAX_STACKTRACE_CHARS = 128 * 1024
  }

  override fun uncaughtException(
    t: Thread,
    e: Throwable,
  ) {
    runCatching {
      val rawTrace = e.stackTraceToString()
      val boundedTrace =
        if (rawTrace.length > MAX_STACKTRACE_CHARS) {
          rawTrace.take(MAX_STACKTRACE_CHARS) + "\n\n[Stack trace truncated to prevent Binder limit crash]"
        } else {
          rawTrace
        }
      val intent =
        Intent(context, activity).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
          putExtra("exception", boundedTrace)
        }
      context.startActivity(intent)
    }.onFailure { launchError ->
      Log.e("GlobalExceptionHandler", "Failed to launch crash handler UI", launchError)
    }
    exitProcess(0)
  }
}
