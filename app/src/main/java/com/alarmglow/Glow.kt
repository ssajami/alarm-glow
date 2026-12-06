package com.alarmglow

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import java.util.Date

const val MIN = 60_000L

/** Scheduling and session start. All entry points funnel into [reschedule]. */
object Glow {
    const val EXTRA_ALARM_AT = "alarmAt"
    const val EXTRA_STAGE2_AT = "stage2At"
    const val EXTRA_TEST = "test"
    const val NOTIF_ID = 1
    private const val CHANNEL = "glow"

    /**
     * Re-read the system's next alarm and arm our own trigger [stage1Min] before it.
     * We deliberately use setExactAndAllowWhileIdle(), NOT setAlarmClock(): an alarm-clock
     * alarm would itself become getNextAlarmClock() and we'd chase our own tail.
     */
    fun reschedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = triggerPi(ctx, test = false)
        am.cancel(pi)

        val p = Prefs(ctx)
        val alarmAt = am.nextAlarmClock?.triggerTime ?: return
        val now = System.currentTimeMillis()
        logAlarm(ctx, p, now, alarmAt)
        if (!inWindow(p, alarmAt)) return // not the morning alarm: ignore it
        val window = p.stage1Min * MIN
        if (alarmAt <= now) return
        // Already glowed for this alarm, or for one just before it (e.g. a snooze re-registers the
        // alarm a few minutes later) — don't wake the screen again.
        if (alarmAt - p.handledAlarmAt in 0..window) return

        val startAt = alarmAt - window
        if (startAt <= now) start(ctx, alarmAt, alarmAt - p.stage2Min * MIN, test = false)
        else setExact(am, startAt, pi)
    }

    fun inWindow(p: Prefs, t: Long): Boolean {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = t }
        val m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        return if (p.windowStart <= p.windowEnd) m in p.windowStart..p.windowEnd
        else m >= p.windowStart || m <= p.windowEnd // window crossing midnight
    }

    /** Record each new next-alarm value, to see if/when the Clock app re-registers it. */
    private fun logAlarm(ctx: Context, p: Prefs, now: Long, alarmAt: Long) {
        val log = p.alarmLog.lines().filter { it.isNotBlank() }
        val entry = "→ next " + fmt(ctx, alarmAt)
        if (log.lastOrNull()?.endsWith(entry) == true) return
        p.alarmLog = (log + "${fmt(ctx, now)} $entry").takeLast(8).joinToString("\n")
    }

    fun scheduleTest(ctx: Context) {
        setExact(ctx.getSystemService(AlarmManager::class.java),
            System.currentTimeMillis() + MIN, triggerPi(ctx, test = true))
    }

    /** Our trigger fired. Test: 1 min stage 1 + 1 min stage 2. Real: re-derive from the live alarm. */
    fun onTrigger(ctx: Context, test: Boolean) {
        if (test) {
            val now = System.currentTimeMillis()
            start(ctx, now + 2 * MIN, now + MIN, test = true)
        } else reschedule(ctx) // start time has passed now, so this starts the glow if still valid
    }

    private fun setExact(am: AlarmManager, at: Long, pi: PendingIntent) {
        // On 31-32 the user can revoke SCHEDULE_EXACT_ALARM; fall back to inexact rather than crash.
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) // fires in Doze too
    }

    private fun triggerPi(ctx: Context, test: Boolean): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, if (test) 1 else 0,
            Intent(ctx, AlarmReceiver::class.java).putExtra(EXTRA_TEST, test),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /**
     * Show the glow. Two paths because neither is reliable alone:
     *  1. Full-screen-intent notification: the system launches GlowActivity, but ONLY when the
     *     screen is off / keyguard is up (otherwise it's just a heads-up).
     *  2. Direct startActivity(): blocked from the background on Android 10+, unless we hold
     *     SYSTEM_ALERT_WINDOW (an explicit exemption). MIUI additionally requires its own
     *     "Display pop-up windows while running in background" toggle.
     * GlowActivity is singleTask, so both landing is harmless.
     */
    fun start(ctx: Context, alarmAt: Long, stage2At: Long, test: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Glow", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(false); enableLights(false); setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })

        val intent = glowIntent(ctx, alarmAt, stage2At, test)
        val pi = PendingIntent.getActivity(ctx, 2, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (test) "Alarm glow (test)" else "Alarm glow")
            .setContentText("Alarm at " + fmt(ctx, alarmAt))
            .setCategory(Notification.CATEGORY_ALARM)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        nm.notify(NOTIF_ID, n)

        if (Settings.canDrawOverlays(ctx)) try { ctx.startActivity(intent) } catch (_: Exception) { }
    }

    /**
     * Strength 1..100 drives two things. 1-50: colour level 2-100% at the minimum 1% screen
     * brightness. 51-100: full colour, screen brightness rising 1% → 50%. (1% brightness alone
     * caps the glow at "barely visible" on AMOLED, whatever the colour.)
     */
    fun brightness(pct: Int): Float = 0.01f + (pct.coerceIn(50, 100) - 50) / 50f * 0.49f

    fun glowIntent(ctx: Context, alarmAt: Long, stage2At: Long, test: Boolean): Intent =
        Intent(ctx, GlowActivity::class.java)
            .putExtra(EXTRA_ALARM_AT, alarmAt).putExtra(EXTRA_STAGE2_AT, stage2At).putExtra(EXTRA_TEST, test)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun dim(color: Int, pct: Int): Int {
        val f = (pct.coerceIn(1, 50) / 50f)
        return Color.rgb((Color.red(color) * f).toInt(), (Color.green(color) * f).toInt(), (Color.blue(color) * f).toInt())
    }

    fun fmt(ctx: Context, t: Long): String =
        DateFormat.format("EEE ", t).toString() + DateFormat.getTimeFormat(ctx).format(Date(t))
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Glow.onTrigger(c, i.getBooleanExtra(Glow.EXTRA_TEST, false))
}

/** Next-alarm changed, boot, app update, clock/timezone change → recompute. */
class EventReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Glow.reschedule(c)
}
