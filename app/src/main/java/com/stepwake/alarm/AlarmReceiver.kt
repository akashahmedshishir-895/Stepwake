package com.stepwake.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Fired by AlarmManager at the alarm time. Starts the ringing service. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = AlarmStore.get(context)
        // Arm tomorrow's occurrence first so the alarm repeats daily until switched off.
        AlarmScheduler.schedule(context)
        if (!store.enabled && !store.ringing) return
        AlarmService.startFresh(context)
    }
}
