package com.stepwake.alarm

import android.app.Application
import android.content.Context
import android.util.Log

/** Saves the stack trace of any crash so the next launch can show it (helps with bug reports). */
class StepWakeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_CRASH, Log.getStackTraceString(error)).commit()
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        const val CRASH_PREFS = "crash"
        const val KEY_CRASH = "last_crash"
    }
}
