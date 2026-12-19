package org.openblock

import android.app.usage.UsageStatsManager
import android.content.Context
import java.util.Calendar

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("openblock", Context.MODE_PRIVATE)

    var apps: Set<String>
        get() = p.getStringSet("apps", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("apps", v).apply()
    var sites: Set<String>
        get() = p.getStringSet("sites", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("sites", v).apply()
    var sessionEnd: Long
        get() = p.getLong("end", 0L)
        set(v) = p.edit().putLong("end", v).apply()
    var strict: Boolean
        get() = p.getBoolean("strict", false)
        set(v) = p.edit().putBoolean("strict", v).apply()
    var schedOn: Boolean
        get() = p.getBoolean("schedOn", false)
        set(v) = p.edit().putBoolean("schedOn", v).apply()
    var schedStart: Int
        get() = p.getInt("schedStart", 9 * 60)
        set(v) = p.edit().putInt("schedStart", v).apply()
    var schedEnd: Int
        get() = p.getInt("schedEnd", 17 * 60)
        set(v) = p.edit().putInt("schedEnd", v).apply()
    /** Calendar.DAY_OF_WEEK values as strings: Sunday=1 .. Saturday=7 */
    var schedDays: Set<String>
        get() = p.getStringSet("schedDays", setOf("2", "3", "4", "5", "6"))!!.toSet()
        set(v) = p.edit().putStringSet("schedDays", v).apply()
    /** Daily limit in minutes per blocked app (0 = off) */
    var limitMin: Int
        get() = p.getInt("limit", 0)
        set(v) = p.edit().putInt("limit", v).apply()

    fun sessionActive() = System.currentTimeMillis() < sessionEnd

    fun scheduleActive(): Boolean {
        if (!schedOn) return false
        val c = Calendar.getInstance()
        if (c.get(Calendar.DAY_OF_WEEK).toString() !in schedDays) return false
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return if (schedStart <= schedEnd) m in schedStart until schedEnd else m >= schedStart || m < schedEnd
    }

    fun limitExceeded(ctx: Context, pkg: String): Boolean {
        if (limitMin <= 0) return false
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return false
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, System.currentTimeMillis()) ?: return false
        return stats.filter { it.packageName == pkg }.sumOf { it.totalTimeInForeground } >= limitMin * 60_000L
    }

    fun blockingNow() = sessionActive() || scheduleActive()
}
