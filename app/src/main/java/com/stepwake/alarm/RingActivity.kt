package com.stepwake.alarm

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.stepwake.alarm.databinding.ActivityRingBinding

/**
 * The screen shown while the alarm rings. It has no dismiss, snooze or close button:
 * back is swallowed, volume keys are swallowed, the screen stays on and shows over the lock screen,
 * and pressing Home brings it straight back. The only way out is walking the chosen number of steps.
 */
class RingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRingBinding
    private lateinit var store: AlarmStore
    private val handler = Handler(Looper.getMainLooper())
    private var closing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = AlarmStore.get(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        binding = ActivityRingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        // Back does nothing while ringing.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })

        RingState.progress.observe(this) { (done, target) -> render(done, target) }
        RingState.finished.observe(this) { if (it) onFinished() }

        render(store.stepsDone, store.ringTarget.coerceAtLeast(1))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (!store.ringing) {
            // Nothing is ringing (already finished, or opened by a stale notification).
            closing = true
            finish()
            return
        }
        RingState.activityVisible = true
    }

    override fun onPause() {
        RingState.activityVisible = false
        super.onPause()
    }

    /** Home / recents pressed while still ringing: come straight back. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (store.ringing && !closing) {
            runCatching {
                startActivity(
                    Intent(this, RingActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            WindowInsetsControllerCompat(window, binding.root).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    /** Swallow the hardware volume keys so the alarm can't be turned down. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP -> {
                if (!closing) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun render(done: Int, target: Int) {
        val remaining = (target - done).coerceAtLeast(0)
        binding.progress.max = target
        binding.progress.setProgressCompat(done, true)
        binding.stepsDone.text = done.toString()
        binding.stepsOf.text = getString(R.string.ring_of_steps, target)
        binding.remaining.text = resources.getQuantityString(R.plurals.ring_remaining, remaining, remaining)
    }

    private fun onFinished() {
        if (closing) return
        closing = true
        binding.title.setText(R.string.ring_done_title)
        binding.remaining.setText(R.string.ring_done_text)
        handler.postDelayed({ finish() }, 1800)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
