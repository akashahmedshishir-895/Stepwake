package com.stepwake.alarm

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that owns everything while the alarm is ringing:
 * loud looping sound on the ALARM stream, vibration, volume lock, wake lock,
 * step counting and the ongoing notification. It keeps working when the screen
 * is off, the app is swiped away or the ring screen is closed.
 */
class AlarmService : Service() {

    companion object {
        const val EXTRA_FRESH = "fresh"
        private const val NOTIF_ID = 1001
        private const val FGS_TYPE = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK

        @Volatile
        var running = false
            private set

        fun startFresh(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AlarmService::class.java).putExtra(EXTRA_FRESH, true)
            )
        }
    }

    private lateinit var store: AlarmStore
    private lateinit var audio: AudioManager
    private val handler = Handler(Looper.getMainLooper())

    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var stepCounter: StepCounter? = null
    private var volumeObserver: ContentObserver? = null

    private var target = 50
    private var done = 0
    private var tick = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        store = AlarmStore.get(this)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        Notifs.ensureChannel(this)

        val fresh = intent?.getBooleanExtra(EXTRA_FRESH, false) == true

        if (running) {
            // Duplicate start while already ringing: just keep the notification up.
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), FGS_TYPE)
            return START_STICKY
        }

        if (!fresh && !store.ringing) {
            // System restarted a service whose alarm was already finished.
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), FGS_TYPE)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (fresh) {
            store.ringTarget = store.steps
            store.stepsDone = 0
        }
        store.ringing = true
        target = store.ringTarget.coerceAtLeast(1)
        done = store.stepsDone.coerceAtLeast(0)
        running = true

        RingState.finished.value = false
        RingState.progress.value = done to target

        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), FGS_TYPE)

        if (done >= target) {
            finishAlarm()
            return START_NOT_STICKY
        }

        acquireWakeLock()
        startSound()
        startVibration()
        lockVolume()
        startStepCounting()
        launchRingScreen()
        handler.post(watchdog)
        return START_STICKY
    }

    // ---------------------------------------------------------------- steps

    private fun startStepCounting() {
        stepCounter = StepCounter(this) { n -> onSteps(n) }.also { it.start() }
    }

    private fun onSteps(n: Int) {
        if (!running || n <= 0) return
        done = (done + n).coerceAtMost(target)
        store.stepsDone = done
        RingState.progress.value = done to target
        notifyUpdate()
        if (done >= target) finishAlarm()
    }

    private fun finishAlarm() {
        store.ringing = false
        store.stepsDone = 0
        running = false
        tearDown()
        RingState.finished.value = true
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------------------------------------------------------- sound

    private fun startSound() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { /* never pause: this is an alarm */ }
            .build()
            .also { audio.requestAudioFocus(it) }

        forceMaxVolume()
        player = createPlayer(attrs)
    }

    private fun createPlayer(attrs: AudioAttributes): MediaPlayer? {
        val candidates = listOfNotNull(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        )
        for (uri in candidates) {
            val p = tryPlayer(attrs) { it.setDataSource(this, uri) }
            if (p != null) return p
        }
        // Bundled fallback so the alarm is never silent.
        return tryPlayer(attrs) { mp ->
            resources.openRawResourceFd(R.raw.alarm_tone).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
        }
    }

    private fun tryPlayer(attrs: AudioAttributes, source: (MediaPlayer) -> Unit): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(attrs)
            source(mp)
            mp.isLooping = true
            mp.setVolume(1f, 1f)
            mp.setOnErrorListener { _, _, _ ->
                // Rebuild on any playback error; the watchdog will recreate it.
                runCatching { mp.release() }
                if (player === mp) player = null
                true
            }
            mp.prepare()
            mp.start()
            mp
        } catch (e: Exception) {
            runCatching { mp.release() }
            null
        }
    }

    private fun ensureSound() {
        val p = player
        val ok = p != null && runCatching { p.isPlaying }.getOrDefault(false)
        if (ok) return
        runCatching { player?.release() }
        player = createPlayer(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
    }

    @Suppress("DEPRECATION")
    private fun startVibration() {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 900, 500), 0)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        runCatching { vibrator?.vibrate(effect, attrs) }
    }

    // ---------------------------------------------------------------- volume lock

    private fun lockVolume() {
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                forceMaxVolume()
            }
        }
        volumeObserver = observer
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
    }

    /** Keeps the ALARM stream at its maximum no matter what the user presses. */
    private fun forceMaxVolume() {
        try {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (audio.isStreamMute(AudioManager.STREAM_ALARM)) {
                audio.adjustStreamVolume(AudioManager.STREAM_ALARM, AudioManager.ADJUST_UNMUTE, 0)
            }
            if (audio.getStreamVolume(AudioManager.STREAM_ALARM) != max) {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
            }
        } catch (_: SecurityException) {
            // Some Do-Not-Disturb configurations refuse volume changes; playback still uses the alarm stream.
        }
    }

    // ---------------------------------------------------------------- keep alive

    private val watchdog = object : Runnable {
        override fun run() {
            if (!running) return
            forceMaxVolume()
            tick++
            if (tick % 4 == 0) {          // every second
                ensureSound()
                ensureWakeLock()
            }
            if (tick % 20 == 0 && !RingState.activityVisible) {   // every 5 seconds
                launchRingScreen()
            }
            handler.postDelayed(this, 250)
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "stepwake:ringing").apply {
            acquire(30 * 60 * 1000L)
        }
    }

    private fun ensureWakeLock() {
        if (wakeLock?.isHeld != true) acquireWakeLock()
    }

    // ---------------------------------------------------------------- UI hooks

    private fun ringIntent(): Intent =
        Intent(this, RingActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun launchRingScreen() {
        // May be blocked by background-launch rules; the full-screen notification is the main path.
        runCatching { startActivity(ringIntent()) }
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 10, ringIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val remaining = (target - done).coerceAtLeast(0)
        return NotificationCompat.Builder(this, Notifs.CHANNEL_RING)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(resources.getQuantityString(R.plurals.notif_text, remaining, remaining))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .build()
    }

    private fun notifyUpdate() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    // ---------------------------------------------------------------- teardown

    private fun tearDown() {
        handler.removeCallbacksAndMessages(null)
        stepCounter?.stop(); stepCounter = null
        runCatching { vibrator?.cancel() }
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        volumeObserver?.let { runCatching { contentResolver.unregisterContentObserver(it) } }
        volumeObserver = null
        focusRequest?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focusRequest = null
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        // If the system destroys us while still ringing, START_STICKY brings the service back
        // and the saved step count is restored from AlarmStore.
        running = false
        tearDown()
        super.onDestroy()
    }
}
