package com.stepwake.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.Calendar

/**
 * Schedules the alarm with AlarmManager.setAlarmClock(), which is exact, survives Doze and
 * needs no special exact-alarm permission (it is the API intended for alarm-clock apps).
 */
object AlarmScheduler {

    private const val REQ_ALARM = 1
    private const val REQ_SHOW = 2

    fun nextTrigger(hour: Int, minute: Int, now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    /** (Re)arms the next occurrence, or cancels if the alarm is switched off. */
    fun schedule(context: Context) {
        val store = AlarmStore.get(context)
        if (!store.enabled) {
            cancel(context)
            return
        }
        setAt(context, nextTrigger(store.hour, store.minute))
    }

    /** Used after a reboot to resume an alarm that was still ringing. */
    fun scheduleIn(context: Context, delayMs: Long) {
        setAt(context, System.currentTimeMillis() + delayMs)
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        am.cancel(alarmIntent(context))
    }

    private fun setAt(context: Context, triggerAtMillis: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        val showIntent = PendingIntent.getActivity(
            context,
            REQ_SHOW,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMillis, showIntent), alarmIntent(context))
        } catch (e: SecurityException) {
            // Exact alarms refused on this device: fall back to the closest inexact alarm.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmIntent(context))
        }
    }

    private fun alarmIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQ_ALARM,
            Intent(context, AlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
}
