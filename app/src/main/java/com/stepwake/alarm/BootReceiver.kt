package com.stepwake.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Re-arms the alarm after a reboot, app update or clock/time-zone change.
 *
 * If the phone was switched off or rebooted while the alarm was ringing, the alarm is NOT
 * forgotten: it is re-fired a few seconds after boot and the step counter starts again from zero.
 * (Android 15 forbids starting media foreground services straight from a boot receiver,
 * so we go through a near-immediate alarm-clock alarm instead.)
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = AlarmStore.get(context)
        val rebooted = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED

        if (store.ringing) {
            if (rebooted && !AlarmService.running) AlarmScheduler.scheduleIn(context, 3_000L)
            return
        }
        AlarmScheduler.schedule(context)
    }
}
