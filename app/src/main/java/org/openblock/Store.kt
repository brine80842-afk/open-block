package org.openblock

import android.app.usage.UsageStatsManager
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class Store(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("openblock", Context.MODE_PRIVATE)
    private fun getSet(k: String): Set<String> = p.getStringSet(k, emptySet())!!.toSet()
    private fun putSet(k: String, v: Set<String>) = p.edit().putStringSet(k, v).apply()
    private fun getI(k: String, d: Int = 0) = p.getInt(k, d)
    private fun putI(k: String, v: Int) = p.edit().putInt(k, v).apply()

    var apps: Set<String>
        get() = getSet("apps")
        set(v) = putSet("apps", v)
    var sites: Set<String>
        get() = getSet("sites")
        set(v) = putSet("sites", v)
    var keywords: Set<String>
        get() = getSet("keywords")
        set(v) = putSet("keywords", v)
    var schedDays: Set<String>
        get() = p.getStringSet("schedDays", setOf("2", "3", "4", "5", "6"))!!.toSet()
        set(v) = putSet("schedDays", v)
    var sessionStart: Long
        get() = p.getLong("start", 0L)
        set(v) = p.edit().putLong("start", v).apply()
    var sessionEnd: Long
        get() = p.getLong("end", 0L)
        set(v) = p.edit().putLong("end", v).apply()
    var strict: Boolean
        get() = p.getBoolean("strict", false)
        set(v) = p.edit().putBoolean("strict", v).apply()
    var muteNotifs: Boolean
        get() = p.getBoolean("mute", true)
        set(v) = p.edit().putBoolean("mute", v).apply()
    var schedOn: Boolean
        get() = p.getBoolean("schedOn", false)
        set(v) = p.edit().putBoolean("schedOn", v).apply()
    var schedStart: Int
        get() = getI("schedStart", 9 * 60)
        set(v) = putI("schedStart", v)
    var schedEnd: Int
        get() = getI("schedEnd", 17 * 60)
        set(v) = putI("schedEnd", v)
    /** Daily minutes allowed per blocked app (0 = off). */
    var limitMin: Int
        get() = getI("limit")
        set(v) = putI("limit", v)
    /** Opens allowed per blocked app per day (0 = off). */
    var launchLimit: Int
        get() = getI("launchLimit")
        set(v) = putI("launchLimit", v)

    private fun day(offset: Int = 0): String {
        val c = Calendar.getInstance(); c.add(Calendar.DAY_OF_YEAR, -offset)
        return SimpleDateFormat("yyyyMMdd", Locale.US).format(c.time)
    }

    fun startSession(min: Int) {
        settle()
        sessionStart = System.currentTimeMillis()
        sessionEnd = sessionStart + min * 60_000L
    }

    fun endSession() {
        if (sessionEnd == 0L) return
        val ran = (minOf(System.currentTimeMillis(), sessionEnd) - sessionStart) / 60_000
        putI("focus_" + day(), getI("focus_" + day()) + ran.toInt())
        sessionStart = 0; sessionEnd = 0
    }

    /** Credits a session that ran out on its own. */
    fun settle() { if (sessionEnd != 0L && System.currentTimeMillis() >= sessionEnd) endSession() }

    fun sessionActive() = System.currentTimeMillis() < sessionEnd
    fun focusToday() = getI("focus_" + day())
    fun blocksToday() = getI("blocks_" + day())
    fun addBlock() = putI("blocks_" + day(), blocksToday() + 1)
    fun bumpLaunch(pkg: String): Int {
        val k = "launch_" + day() + "_" + pkg
        val n = getI(k) + 1; putI(k, n); return n
    }
    fun streak(): Int {
        var i = if (focusToday() > 0) 0 else 1
        var n = 0
        while (i < 365 && getI("focus_" + day(i)) > 0) { n++; i++ }
        return n
    }

    fun scheduleActive(): Boolean {
        if (!schedOn) return false
        val c = Calendar.getInstance()
        if (c.get(Calendar.DAY_OF_WEEK).toString() !in schedDays) return false
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return if (schedStart <= schedEnd) m in schedStart until schedEnd else m >= schedStart || m < schedEnd
    }

    fun limitExceeded(pkg: String): Boolean {
        if (limitMin <= 0) return false
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return false
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis
        val s = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, System.currentTimeMillis()) ?: return false
        return s.filter { it.packageName == pkg }.sumOf { it.totalTimeInForeground } >= limitMin * 60_000L
    }

    fun blockingNow() = sessionActive() || scheduleActive()
}
