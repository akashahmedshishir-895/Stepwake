package com.stepwake.alarm

import android.content.Context
import android.content.SharedPreferences

/**
 * Single source of truth for the one alarm and its ringing state.
 *
 * Stored in device-protected storage so the alarm can be re-armed and can ring
 * right after a reboot, even before the user unlocks the phone for the first time.
 */
class AlarmStore private constructor(context: Context) {

    private val prefs: SharedPreferences =
        (context.applicationContext ?: context)
            .createDeviceProtectedStorageContext()
            .getSharedPreferences("stepwake_alarm", Context.MODE_PRIVATE)

    var hour: Int
        get() = prefs.getInt(K_HOUR, 7)
        set(v) = prefs.edit().putInt(K_HOUR, v).apply()

    var minute: Int
        get() = prefs.getInt(K_MINUTE, 0)
        set(v) = prefs.edit().putInt(K_MINUTE, v).apply()

    /** Steps the user chose to walk to switch the alarm off. */
    var steps: Int
        get() = prefs.getInt(K_STEPS, 50)
        set(v) = prefs.edit().putInt(K_STEPS, v).apply()

    var enabled: Boolean
        get() = prefs.getBoolean(K_ENABLED, false)
        set(v) = prefs.edit().putBoolean(K_ENABLED, v).apply()

    /** True from the moment the alarm starts ringing until the step goal is reached. */
    var ringing: Boolean
        get() = prefs.getBoolean(K_RINGING, false)
        set(v) {
            prefs.edit().putBoolean(K_RINGING, v).commit()
        }

    /** Step goal frozen at the moment the alarm started ringing. */
    var ringTarget: Int
        get() = prefs.getInt(K_RING_TARGET, 50)
        set(v) {
            prefs.edit().putInt(K_RING_TARGET, v).apply()
        }

    var stepsDone: Int
        get() = prefs.getInt(K_STEPS_DONE, 0)
        set(v) {
            prefs.edit().putInt(K_STEPS_DONE, v).apply()
        }

    companion object {
        private const val K_HOUR = "hour"
        private const val K_MINUTE = "minute"
        private const val K_STEPS = "steps"
        private const val K_ENABLED = "enabled"
        private const val K_RINGING = "ringing"
        private const val K_RING_TARGET = "ring_target"
        private const val K_STEPS_DONE = "steps_done"

        const val MIN_STEPS = 10
        const val MAX_STEPS = 500
        const val STEP_INCREMENT = 10

        @Volatile
        private var instance: AlarmStore? = null

        fun get(context: Context): AlarmStore =
            instance ?: synchronized(this) {
                instance ?: AlarmStore(context).also { instance = it }
            }
    }
}
