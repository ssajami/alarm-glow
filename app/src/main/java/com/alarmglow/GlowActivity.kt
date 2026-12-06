package com.alarmglow

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/** Full-screen, near-black solid colour over the lock screen. */
class GlowActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var view: View
    private var alarmAt = 0L
    private var stage2At = 0L
    private var test = false
    private var createdAt = 0L

    private val tick = Runnable { update() }
    private val dismiss = Runnable { end("held 2 s") }

    // Diagnostic trace of this session (events with seconds since start), shown on the main screen.
    private val trace = StringBuilder()
    private fun log(e: String) {
        trace.append(String.format("%.1fs %s\n", (System.currentTimeMillis() - createdAt) / 1000.0, e))
        Log.d("AlarmGlow", e)
        Prefs(this).lastTrace = trace.toString()
    }
    private fun end(reason: String) { log("END: $reason"); finish() }

    /**
     * Next-alarm changed. MIUI's Clock changes it at its own checkpoints (−15 min) too, so only end
     * when no alarm for this morning remains: it rang (next is tomorrow), was snoozed or turned off.
     * Re-check after 2 s in case the Clock unregisters and re-registers in two steps.
     */
    private val alarmChanged = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (test) return
            log("next alarm changed")
            h.postDelayed({ if (!Glow.confirmed(this@GlowActivity, alarmAt)) end("Clock alarm rang / snoozed / turned off") }, 2000)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        createdAt = System.currentTimeMillis()
        log("create" + if (intent.getBooleanExtra(Glow.EXTRA_TEST, false)) " (test)" else "")
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true) // show over keyguard without unlocking (MIUI also needs "Show on lock screen")
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            if (Build.VERSION.SDK_INT >= 28)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        // Black root (AMOLED: black pixels are off) holding the coloured view: full screen or a thin edge line.
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        view = View(this)
        root.addView(view)
        setContentView(root)
        // Taps are swallowed; holding 2 s dismisses (platform long-press is only ~0.5 s).
        root.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> h.postDelayed(dismiss, 2000)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> h.removeCallbacks(dismiss)
            }
            true
        }

        // NEXT_ALARM_CLOCK_CHANGED is a protected system broadcast, so EXPORTED is safe.
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(alarmChanged, IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED), RECEIVER_EXPORTED)
        else
            registerReceiver(alarmChanged, IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))

        load(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        load(i)
    }

    private fun load(i: Intent) {
        alarmAt = i.getLongExtra(Glow.EXTRA_ALARM_AT, 0L)
        stage2At = i.getLongExtra(Glow.EXTRA_STAGE2_AT, 0L)
        test = i.getBooleanExtra(Glow.EXTRA_TEST, false)
        update()
    }

    override fun onResume() {
        super.onResume()
        log("resume")
        hideSystemBars()
    }

    override fun onPause() { super.onPause(); log("pause") }

    /** Recolour; re-run every 30 s or exactly at the next stage boundary, whichever is first. */
    private fun update() {
        h.removeCallbacks(tick)
        val now = System.currentTimeMillis()
        val endAt = if (test) alarmAt else alarmAt + MIN // +1 min safety in case the ring isn't detected
        if (now >= endAt) { end("time up"); return }
        val p = Prefs(this)
        view.setBackgroundColor(Glow.dim(if (now < stage2At) p.color1 else p.color2, p.strength))
        view.layoutParams = if (p.style == 0) FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        else FrameLayout.LayoutParams(dp(8), MATCH_PARENT, if (p.style == 1) Gravity.START else Gravity.END).apply {
            // Shift the line 0-3 px each minute so the same OLED pixels don't wear out every morning.
            val shift = ((now / MIN) % 4).toInt(); if (p.style == 1) leftMargin = shift else rightMargin = shift
        }
        // Per-window brightness override; ignores the system slider / auto-brightness.
        window.attributes = window.attributes.apply { screenBrightness = Glow.brightness(p.strength) }
        val next = listOf(30_000L, stage2At - now, endAt - now).filter { it > 0 }.min()
        h.postDelayed(tick, next)
    }

    // When the Clock's alarm activity covers us (or the user presses power), we stop → end session.
    // Grace period: when launched with the screen off, some devices briefly stop/unfocus the
    // activity during the keyguard/screen-on transition.
    override fun onStop() {
        super.onStop()
        log("stop")
        if (pastGrace() && !isChangingConfigurations) end("stopped (covered / screen off)")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        log(if (hasFocus) "focus+" else "focus-")
        if (hasFocus) hideSystemBars()
        else if (pastGrace()) h.postDelayed({ if (!hasWindowFocus()) end("focus lost") }, 1500)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun pastGrace() = System.currentTimeMillis() - createdAt > 5000

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        log("destroy" + if (isFinishing) "" else " (by system)")
        unregisterReceiver(alarmChanged)
        getSystemService(NotificationManager::class.java).cancel(Glow.NOTIF_ID)
        if (!test) Prefs(this).handledAlarmAt = alarmAt
        Glow.reschedule(this) // arm the trigger for the next alarm
        super.onDestroy()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }
}
