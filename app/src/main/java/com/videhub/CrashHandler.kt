package com.videhub

import android.content.Context
import android.util.Log

object CrashHandler : Thread.UncaughtExceptionHandler {
    private const val TAG = "CrashHandler"

    @Volatile
    private var defaultHandler: Thread.UncaughtExceptionHandler? = null
    @Volatile
    private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current !== this) {
            defaultHandler = current
            Thread.setDefaultUncaughtExceptionHandler(this)
        }
    }

    override fun uncaughtException(t: Thread, e: Throwable) {
        try {
            val stackTrace = Log.getStackTraceString(e)
            appContext?.let { ctx ->
                val prefs = ctx.getSharedPreferences("crash_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("last_crash", stackTrace).commit()
            }
        } catch (persistError: Exception) {
            Log.e(TAG, "Failed to persist crash log", persistError)
        } finally {
            val previous = defaultHandler
            if (previous != null && previous !== this) {
                previous.uncaughtException(t, e)
            }
        }
    }
}
