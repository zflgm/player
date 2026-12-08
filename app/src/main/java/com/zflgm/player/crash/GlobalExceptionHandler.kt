package com.zflgm.player.crash

import android.content.Context
import android.content.Intent
import kotlin.system.exitProcess

class GlobalExceptionHandler(
    private val context: Context,
    private val activity: Class<*>,
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(t: Thread, e: Throwable) {
        val intent = Intent(context, activity)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        intent.putExtra("exception", e.stackTraceToString())
        context.startActivity(intent)
        // The default handler terminates the process before the crash activity can render.
        // Post the report first, then exit so the crash screen stays alive.
        exitProcess(1)
    }
}
