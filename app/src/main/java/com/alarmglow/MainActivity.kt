package com.alarmglow

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** Settings + status + permission checklist. Views built in code: no layout XML needed. */
class MainActivity : Activity() {
    private val p by lazy { Prefs(this) }
    private lateinit var status: TextView
    private lateinit var perms: LinearLayout

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        status = TextView(this).apply { textSize = 16f }
        root.addView(status)

        root.addView(header("Timing (minutes before alarm)"))
        root.addView(numberRow("Stage 1 starts", p.stage1Min) { p.stage1Min = it })
        root.addView(numberRow("Stage 2 starts", p.stage2Min) { p.stage2Min = it })

        root.addView(header("Morning window (only alarms between these times)"))
        root.addView(timeRow("From", p.windowStart) { p.windowStart = it })
        root.addView(timeRow("To", p.windowEnd) { p.windowEnd = it })

        root.addView(header("Stage 1 colour")); root.addView(swatches({ p.color1 }) { p.color1 = it })
        root.addView(header("Stage 2 colour")); root.addView(swatches({ p.color2 }) { p.color2 = it })

        root.addView(header("Shape"))
        root.addView(RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            listOf("Full screen", "Left edge line", "Right edge line").forEachIndexed { i, label ->
                addView(RadioButton(context).apply { id = 100 + i; text = label })
            }
            check(100 + p.style)
            setOnCheckedChangeListener { _, id -> p.style = id - 100 }
        })

        val strengthLabel = header("Glow strength: ${p.strength}%")
        root.addView(strengthLabel)
        root.addView(SeekBar(this).apply {
            max = 100; progress = p.strength
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) {
                    p.strength = v.coerceAtLeast(1); strengthLabel.text = "Glow strength: ${p.strength}%"
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        })

        root.addView(Button(this).apply {
            text = "Preview now (2 min, hold 2 s to close)"
            setOnClickListener {
                val now = System.currentTimeMillis()
                startActivity(Glow.glowIntent(this@MainActivity, now + 2 * MIN, now + MIN, test = true))
            }
        })
        root.addView(Button(this).apply {
            text = "Test in 1 minute"
            setOnClickListener {
                Glow.scheduleTest(this@MainActivity)
                Toast.makeText(this@MainActivity, "Lock the phone and wait ~1 min (1 min each stage)", Toast.LENGTH_LONG).show()
            }
        })

        root.addView(header("Permissions"))
        perms = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(perms)
        setContentView(ScrollView(this).apply { addView(root) })

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
    }

    override fun onResume() {
        super.onResume()
        Glow.reschedule(this) // "app open" reschedule point
        refresh()
    }

    private fun refresh() {
        val ac = getSystemService(AlarmManager::class.java).nextAlarmClock
        status.text = if (ac == null) "No upcoming alarm found.\nSet one in the Clock app." else buildString {
            val t = ac.triggerTime
            append("Next alarm: ${Glow.fmt(this@MainActivity, t)}")
            ac.showIntent?.creatorPackage?.let { append("\n(set by $it)") }
            append("\nGlow starts: ${Glow.fmt(this@MainActivity, t - p.stage1Min * MIN)}")
            append("\nStage 2 from: ${Glow.fmt(this@MainActivity, t - p.stage2Min * MIN)}")
            if (!Glow.inWindow(p, t)) append("\nOutside morning window: no glow for this one.")
            if (t - p.handledAlarmAt in 0..p.stage1Min * MIN) append("\nAlready shown/dismissed for this alarm.")
        }
        // Diagnostics for the "alarm shown 1 h early" question.
        status.append("\n\nNow: ${Glow.fmt(this, System.currentTimeMillis())} (${java.util.TimeZone.getDefault().id})")
        Settings.System.getString(contentResolver, "next_alarm_formatted")?.takeIf { it.isNotBlank() }
            ?.let { status.append("\nClock app's own text: $it") }
        if (p.alarmLog.isNotEmpty()) status.append("\nNext-alarm history:\n" + p.alarmLog)
        if (p.lastTrace.isNotEmpty()) status.append("\n\nLast glow session:\n" + p.lastTrace.trim())

        val nm = getSystemService(NotificationManager::class.java)
        val pkgUri = Uri.parse("package:$packageName")
        perms.removeAllViews()
        permRow("Notifications", "Required: the glow is launched by a silent notification.",
            nm.areNotificationsEnabled()) {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        permRow("Exact alarms", "Start the glow on the minute, even in Doze.",
            Build.VERSION.SDK_INT < 31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) {
            if (Build.VERSION.SDK_INT >= 31) open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri))
        }
        permRow("Full-screen intent", "Lets the notification turn the screen on and show the glow.",
            Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent()) {
            if (Build.VERSION.SDK_INT >= 34) open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkgUri))
        }
        permRow("Display over other apps", "Fallback: allows starting the glow from the background.",
            Settings.canDrawOverlays(this)) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri))
        }
        permRow("Ignore battery optimisations", "Keeps alarms/broadcasts from being deferred.",
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri))
        }
        // Xiaomi-only toggles. Status via MIUI's private app-ops (best guess; "?" if unreadable).
        permRow("Xiaomi: Autostart", "Lets MIUI deliver boot/alarm-change events to a closed app.",
            miuiOp(10008)) { openMiui(autostartFirst = true) }
        permRow("Xiaomi: Show on lock screen", "Without it MIUI hides the glow behind the lock screen.",
            miuiOp(10020)) { openMiui() }
        permRow("Xiaomi: Pop-up windows in background", "MIUI's own block on background activity starts.",
            miuiOp(10021)) { openMiui() }
    }

    /** MIUI custom app-op (10008 autostart, 10020 show-when-locked, 10021 bg start). Hidden API → reflection. */
    private fun miuiOp(op: Int): Boolean? = try {
        val m = AppOpsManager::class.java.getMethod("checkOpNoThrow",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        when (m.invoke(getSystemService(AppOpsManager::class.java), op, Process.myUid(), packageName) as Int) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> false
            else -> null
        }
    } catch (_: Throwable) { null }

    /** Try MIUI's permission editor / autostart screen, falling back to the standard app details page. */
    private fun openMiui(autostartFirst: Boolean = false) {
        val editor = Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", packageName)
        val editorExplicit = Intent(editor).setClassName("com.miui.securitycenter",
            "com.miui.permcenter.permissions.PermissionsEditorActivity")
        val autostart = Intent().setComponent(ComponentName("com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        val order = if (autostartFirst) listOf(autostart, editor, editorExplicit) else listOf(editor, editorExplicit, autostart)
        for (i in order + details) if (tryStart(i)) return
    }

    private fun open(i: Intent) {
        if (!tryStart(i)) tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    // OEM screens may be missing or non-exported (SecurityException), so just try.
    private fun tryStart(i: Intent) = try { startActivity(i); true } catch (_: Exception) { false }

    // ---- tiny view helpers ----

    private fun permRow(name: String, why: String, ok: Boolean?, action: () -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
        val (mark, col) = when (ok) { true -> "✓" to 0xFF2E7D32.toInt(); false -> "✗" to 0xFFC62828.toInt(); null -> "?" to Color.GRAY }
        row.addView(TextView(this).apply { text = mark; setTextColor(col); textSize = 20f; setPadding(0, 0, dp(10), 0) })
        row.addView(TextView(this).apply { text = "$name\n$why"; textSize = 13f },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Button(this).apply { text = "Open"; setOnClickListener { action() } })
        perms.addView(row)
    }

    private fun header(t: String) = TextView(this).apply {
        text = t; textSize = 15f; setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, dp(18), 0, dp(6))
    }

    private fun numberRow(label: String, value: Int, save: (Int) -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply { text = label }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText(value.toString()); minEms = 3
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) {
                    val v = s.toString().toIntOrNull()?.takeIf { it in 1..240 } ?: return
                    save(v); Glow.reschedule(this@MainActivity); refresh()
                }
                override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            })
        })
    }

    /** Row of preset colour squares; the selected one gets a thick black border. */
    /** "HH:mm" field; saved when it parses. */
    private fun timeRow(label: String, value: Int, save: (Int) -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply { text = label }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(EditText(context).apply {
            inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
            setText(String.format("%02d:%02d", value / 60, value % 60)); minEms = 3
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) {
                    val m = Regex("""^(\d{1,2}):(\d{2})$""").find(s.toString().trim()) ?: return
                    val (h, mi) = m.destructured
                    if (h.toInt() > 23 || mi.toInt() > 59) return
                    save(h.toInt() * 60 + mi.toInt()); Glow.reschedule(this@MainActivity); refresh()
                }
                override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            })
        })
    }

    private fun swatches(get: () -> Int, set: (Int) -> Unit): LinearLayout = LinearLayout(this).apply {
        tag = get
        for (c in Prefs.PRESETS) addView(View(context).apply {
            tag = c
            setOnClickListener { set(c); paint(this.parent as LinearLayout) }
        }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(8) })
        paint(this)
    }

    @Suppress("UNCHECKED_CAST")
    private fun paint(row: LinearLayout) {
        val selected = (row.tag as () -> Int)()
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i); val c = v.tag as Int
            v.background = GradientDrawable().apply {
                setColor(c); cornerRadius = dp(6).toFloat()
                setStroke(if (c == selected) dp(4) else dp(1), if (c == selected) Color.BLACK else Color.LTGRAY)
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
