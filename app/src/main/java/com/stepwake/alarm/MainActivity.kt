package com.stepwake.alarm

import android.Manifest
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.appcompat.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.stepwake.alarm.databinding.ActivityMainBinding
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    private enum class Issue { NOTIFICATIONS, FULL_SCREEN, STEP_PERMISSION }

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: AlarmStore
    private var rendering = false
    private var currentIssue: Issue? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshIssue()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        store = AlarmStore.get(this)
        Notifs.ensureChannel(this)

        binding.slider.valueFrom = AlarmStore.MIN_STEPS.toFloat()
        binding.slider.valueTo = AlarmStore.MAX_STEPS.toFloat()
        binding.slider.stepSize = AlarmStore.STEP_INCREMENT.toFloat()
        binding.slider.setLabelFormatter { getString(R.string.steps_count, it.toInt()) }

        binding.timeCard.setOnClickListener { pickTime() }
        binding.slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                store.steps = value.toInt()
                renderSteps()
            }
        }
        binding.alarmSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) setEnabled(checked)
        }
        binding.fixButton.setOnClickListener { fixIssue() }
        showLastCrashIfAny()
    }

    private fun showLastCrashIfAny() {
        val prefs = getSharedPreferences(StepWakeApp.CRASH_PREFS, Context.MODE_PRIVATE)
        val crash = prefs.getString(StepWakeApp.KEY_CRASH, null) ?: return
        prefs.edit().remove(StepWakeApp.KEY_CRASH).apply()
        AlertDialog.Builder(this)
            .setTitle("StepWake crashed last time")
            .setMessage(crash.take(1500))
            .setPositiveButton("Copy") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("crash", crash))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (store.ringing) {
            // An alarm is ringing: nothing in this screen may be touched.
            startActivity(
                Intent(this, RingActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
            finish()
            return
        }
        render()
        refreshIssue()
    }

    // ------------------------------------------------------------ actions

    private fun pickTime() {
        TimePickerDialog(
            this,
            { _, h, m ->
                store.hour = h
                store.minute = m
                setEnabled(true)
            },
            store.hour,
            store.minute,
            DateFormat.is24HourFormat(this)
        ).show()
    }

    private fun setEnabled(enabled: Boolean) {
        store.enabled = enabled
        AlarmScheduler.schedule(this)
        if (enabled) {
            runCatching { requestMissingPermissions() }
            Toast.makeText(this, getString(R.string.toast_alarm_set, timeUntilText()), Toast.LENGTH_LONG).show()
        }
        render()
    }

    private fun requestMissingPermissions() {
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !granted(Manifest.permission.POST_NOTIFICATIONS)
        ) wanted += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !granted(Manifest.permission.ACTIVITY_RECOGNITION)
        ) wanted += Manifest.permission.ACTIVITY_RECOGNITION
        if (wanted.isNotEmpty()) permissionLauncher.launch(wanted.toTypedArray())
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------ rendering

    private fun render() {
        rendering = true
        binding.timeText.text = formatTime(store.hour, store.minute)
        binding.slider.value = store.steps.toFloat()
            .coerceIn(AlarmStore.MIN_STEPS.toFloat(), AlarmStore.MAX_STEPS.toFloat())
        binding.alarmSwitch.isChecked = store.enabled
        renderSteps()
        binding.nextRing.text =
            if (store.enabled) getString(R.string.rings_in, timeUntilText())
            else getString(R.string.alarm_off)
        binding.timeCard.alpha = if (store.enabled) 1f else 0.6f
        rendering = false
    }

    private fun renderSteps() {
        binding.stepsValue.text = getString(R.string.steps_count, store.steps)
        val meters = (store.steps * 0.75).toInt()
        binding.stepsHint.text = getString(R.string.steps_hint, meters)
    }

    private fun formatTime(hour: Int, minute: Int): String {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
        }
        return DateFormat.getTimeFormat(this).format(c.time)
    }

    private fun timeUntilText(): String {
        val diff = AlarmScheduler.nextTrigger(store.hour, store.minute) - System.currentTimeMillis()
        val totalMinutes = (diff / 60_000L).toInt()
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return when {
            totalMinutes < 1 -> getString(R.string.less_than_minute)
            h == 0 -> getString(R.string.minutes_only, m)
            else -> getString(R.string.hours_minutes, h, m)
        }
    }

    // ------------------------------------------------------------ permission health

    private fun refreshIssue() {
        val nm = getSystemService(NotificationManager::class.java)
        currentIssue = when {
            !NotificationManagerCompat.from(this).areNotificationsEnabled() -> Issue.NOTIFICATIONS
            Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent() -> Issue.FULL_SCREEN
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                !granted(Manifest.permission.ACTIVITY_RECOGNITION) -> Issue.STEP_PERMISSION
            else -> null
        }
        val issue = currentIssue
        binding.warningCard.visibility = if (issue == null) android.view.View.GONE else android.view.View.VISIBLE
        binding.warningText.setText(
            when (issue) {
                Issue.NOTIFICATIONS -> R.string.issue_notifications
                Issue.FULL_SCREEN -> R.string.issue_full_screen
                Issue.STEP_PERMISSION -> R.string.issue_steps
                null -> R.string.issue_notifications
            }
        )
    }

    private fun fixIssue() {
        when (currentIssue) {
            Issue.NOTIFICATIONS -> startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
            Issue.FULL_SCREEN -> if (Build.VERSION.SDK_INT >= 34) startActivity(
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))
            )
            Issue.STEP_PERMISSION -> {
                val asked = shouldShowRequestPermissionRationale(Manifest.permission.ACTIVITY_RECOGNITION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && (asked || !everAsked())) {
                    markAsked()
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
                } else {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    )
                }
            }
            null -> Unit
        }
    }

    private fun everAsked() = getPreferences(MODE_PRIVATE).getBoolean("asked_activity", false)
    private fun markAsked() = getPreferences(MODE_PRIVATE).edit().putBoolean("asked_activity", true).apply()
}
