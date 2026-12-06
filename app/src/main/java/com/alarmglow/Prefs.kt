package com.alarmglow

import android.content.Context

/** Settings + a little state, stored in SharedPreferences. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("glow", Context.MODE_PRIVATE)

    var stage1Min: Int
        get() = sp.getInt("stage1", 30)
        set(v) = sp.edit().putInt("stage1", v).apply()
    var stage2Min: Int
        get() = sp.getInt("stage2", 15)
        set(v) = sp.edit().putInt("stage2", v).apply()
    var color1: Int
        get() = sp.getInt("color1", PRESETS[0])
        set(v) = sp.edit().putInt("color1", v).apply()
    var color2: Int
        get() = sp.getInt("color2", PRESETS[1])
        set(v) = sp.edit().putInt("color2", v).apply()
    /** 1..100 — scales the colour's RGB. Very dim by default (AMOLED: dark pixels emit almost nothing). */
    var strength: Int
        get() = sp.getInt("strength", 10)
        set(v) = sp.edit().putInt("strength", v).apply()
    /** Trigger time of the last alarm whose glow already ran / was dismissed. Prevents re-glowing. */
    var handledAlarmAt: Long
        get() = sp.getLong("handled", 0L)
        set(v) = sp.edit().putLong("handled", v).apply()

    /** 0 = full screen, 1 = line on left edge, 2 = line on right edge. */
    var style: Int
        get() = sp.getInt("style", 2)
        set(v) = sp.edit().putInt("style", v).apply()

    /** Only glow for alarms whose time of day is in [windowStart, windowEnd] (minutes after midnight). */
    var windowStart: Int
        get() = sp.getInt("winStart", 4 * 60 + 30)
        set(v) = sp.edit().putInt("winStart", v).apply()
    var windowEnd: Int
        get() = sp.getInt("winEnd", 9 * 60)
        set(v) = sp.edit().putInt("winEnd", v).apply()

    /** Diagnostic: recent changes of the system's next-alarm value ("seen at → next alarm"). */
    var alarmLog: String
        get() = sp.getString("alarmLog", "") ?: ""
        set(v) = sp.edit().putString("alarmLog", v).apply()

    /** Event trace of the last glow session, for diagnosing early exits. */
    var lastTrace: String
        get() = sp.getString("trace", "") ?: ""
        set(v) = sp.edit().putString("trace", v).apply()

    companion object {
        val PRESETS = intArrayOf(
            0xFF0040FF.toInt(), // blue
            0xFF00C040.toInt(), // green
            0xFFFF0000.toInt(), // red
            0xFFFF8000.toInt(), // amber
            0xFF8000FF.toInt(), // purple
            0xFF00C0C0.toInt(), // cyan
            0xFFFFFFFF.toInt(), // white
        )
    }
}
