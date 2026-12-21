package org.openblock

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class Profile(
    val id: String, var name: String, var kind: String,
    var sites: Set<String> = emptySet(), var keywords: Set<String> = emptySet(),
    var schedOn: Boolean = false, var schedStart: Int = 540, var schedEnd: Int = 1020,
    var schedDays: Set<String> = setOf("2", "3", "4", "5", "6"),
    var minutes: Int = 60, var cycleFocus: Int = 0, var cycleBreak: Int = 0,
    var mute: Boolean = true, var minLock: Int = 0
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("kind", kind)
        put("sites", JSONArray(sites.toList())); put("keywords", JSONArray(keywords.toList()))
        put("schedOn", schedOn); put("schedStart", schedStart); put("schedEnd", schedEnd)
        put("schedDays", JSONArray(schedDays.toList()))
        put("minutes", minutes); put("cycleFocus", cycleFocus); put("cycleBreak", cycleBreak); put("mute", mute); put("minLock", minLock)
    }

    companion object {
        private fun JSONObject.strs(k: String, d: Set<String>): Set<String> {
            val a = optJSONArray(k) ?: return d
            return (0 until a.length()).map { a.getString(it) }.toSet()
        }
        fun fromJson(o: JSONObject) = Profile(
            o.getString("id"), o.getString("name"), o.optString("kind", "custom"),
            o.strs("sites", emptySet()), o.strs("keywords", emptySet()),
            o.optBoolean("schedOn"), o.optInt("schedStart", 540), o.optInt("schedEnd", 1020),
            o.strs("schedDays", setOf("2", "3", "4", "5", "6")),
            o.optInt("minutes", 60), o.optInt("cycleFocus"), o.optInt("cycleBreak"), o.optBoolean("mute", true), o.optInt("minLock")
        )
        val ALL_DAYS = setOf("1", "2", "3", "4", "5", "6", "7")
    }
}

class Phase(val focus: Boolean, val leftMs: Long, val frac: Float)

class Store(private val ctx: Context) {
    val accountId: String = Accounts.currentId(ctx)
    /** Per-profile data: settings, safe apps, stats. */
    private val p = ctx.getSharedPreferences(Accounts.prefsName(accountId), Context.MODE_PRIVATE)
    /** Device-wide state: the running session, the daily parachute and the trusted clock. */
    private val dev = ctx.getSharedPreferences("ob_device", Context.MODE_PRIVATE)
    private val bootCount by lazy {
        try { Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1) } catch (e: Exception) { -1 }
    }
    private var cache: List<Profile>? = null
    private var slotsCache: List<String>? = null
    private var safeCache: Set<String>? = null
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        when (k) {
            "profiles" -> cache = null
            "slots", "slotCount" -> { slotsCache = null; safeCache = null }
        }
    }
    init { p.registerOnSharedPreferenceChangeListener(listener) }

    // ---- settings ----
    var dark: Boolean
        get() = p.getBoolean("dark", true)
        set(v) = p.edit().putBoolean("dark", v).apply()
    /** Keeps Settings and the uninstaller closed during a session. */
    var strict: Boolean
        get() = p.getBoolean("strict", true)
        set(v) = p.edit().putBoolean("strict", v).apply()
    /** Keep the screen on while the focus screen is showing during a session. */
    var keepAwake: Boolean
        get() = p.getBoolean("keepAwake", true)
        set(v) = p.edit().putBoolean("keepAwake", v).apply()
    /** Dim to near-black after 20 s without touch, to save battery on long locks. */
    var dimIdle: Boolean
        get() = p.getBoolean("dimIdle", true)
        set(v) = p.edit().putBoolean("dimIdle", v).apply()
    var active: String
        get() = p.getString("active", "focus")!!
        set(v) = p.edit().putString("active", v).apply()

    // ---- profiles ----
    private fun defaults() = listOf(
        Profile("focus", "Deep focus", "focus", minutes = 60),
        Profile("study", "Study", "study",
            sites = setOf("youtube.com", "reddit.com", "instagram.com", "tiktok.com", "x.com"),
            minutes = 120, cycleFocus = 25, cycleBreak = 5),
        Profile("sleep", "Sleep", "sleep", schedStart = 22 * 60, schedEnd = 7 * 60,
            schedDays = Profile.ALL_DAYS, minutes = 480)
    )

    fun profiles(): List<Profile> {
        cache?.let { return it }
        val s = p.getString("profiles", null)
        var list = if (s == null) defaults().also { saveAll(it) }
        else JSONArray(s).let { a -> (0 until a.length()).map { Profile.fromJson(a.getJSONObject(it)) } }
        if (!p.getBoolean("lockdownSeeded", false)) {
            p.edit().putBoolean("lockdownSeeded", true).apply()
            if (list.none { it.id == "lockdown" }) { list = list + lockdown(); saveAll(list) }
        }
        cache = list; return list
    }
    private fun lockdown() = Profile("lockdown", "Lockdown", "lockdown", minutes = 1440, minLock = 1440)
    fun saveAll(l: List<Profile>) { cache = l; p.edit().putString("profiles", JSONArray(l.map { it.toJson() }).toString()).apply() }
    fun save(pr: Profile) = saveAll(profiles().map { if (it.id == pr.id) pr else it })
    fun cur(): Profile = profiles().find { it.id == active } ?: profiles().first()

    // ---- home slots (safe apps) ----
    var slotCount: Int
        get() = p.getInt("slotCount", 5)
        set(v) {
            slotsCache = null; safeCache = null
            p.edit().putInt("slotCount", v).apply()
        }
    fun slots(): List<String> {
        slotsCache?.let { return it }
        val a = JSONArray(p.getString("slots", "[]"))
        val res = List(slotCount) { if (it < a.length()) a.optString(it, "") else "" }
        slotsCache = res
        return res
    }
    fun setSlot(i: Int, pkg: String) {
        if (pkg.isNotEmpty() && isStrictPkg(pkg)) return
        val l = slots().toMutableList(); l[i] = pkg
        slotsCache = l; safeCache = null
        p.edit().putString("slots", JSONArray(l).toString()).apply()
    }
    fun addSlot() { if (slotCount < 30) slotCount += 1 }
    fun removeSlot(i: Int) {
        if (slotCount <= 5) return
        val l = slots().toMutableList(); l.removeAt(i)
        slotsCache = l; safeCache = null
        p.edit().putString("slots", JSONArray(l).toString()).putInt("slotCount", l.size).apply()
    }
    fun safe(): Set<String> {
        safeCache?.let { return it }
        val res = slots().filter { it.isNotEmpty() && !isStrictPkg(it) }.toSet()
        safeCache = res
        return res
    }

    fun toggleSafeApp(pkg: String, allow: Boolean) {
        if (isStrictPkg(pkg)) return
        val cur = slots().filter { it.isNotEmpty() && !isStrictPkg(it) }.toMutableList()
        if (allow) {
            if (pkg !in cur && cur.size < 30) cur.add(pkg)
        } else {
            cur.removeAll { it == pkg }
        }
        val newCount = maxOf(5, cur.size)
        val padded = List(newCount) { if (it < cur.size) cur[it] else "" }
        slotsCache = padded; safeCache = null
        p.edit().putString("slots", JSONArray(padded).toString()).putInt("slotCount", newCount).apply()
    }

    // ---- session + parachute ----
    var sessionProfile: String
        get() = dev.getString("sProfile", "")!!
        set(v) = dev.edit().putString("sProfile", v).apply()
    var sessionStart: Long
        get() = dev.getLong("start", 0L)
        set(v) = dev.edit().putLong("start", v).apply()
    var sessionEnd: Long
        get() = dev.getLong("end", 0L)
        set(v) = dev.edit().putLong("end", v).apply()
    private var cf: Int
        get() = dev.getInt("cf", 0)
        set(v) = dev.edit().putInt("cf", v).apply()
    private var cb: Int
        get() = dev.getInt("cb", 0)
        set(v) = dev.edit().putInt("cb", v).apply()

    /**
     * Trusted time. Anchored to the system clock once per boot, then advanced by the monotonic clock,
     * so changing the phone's date or time during a session can't shorten it.
     */
    fun now(): Long {
        val el = SystemClock.elapsedRealtime()
        val aBoot = dev.getInt("aBoot", -2); val aWall = dev.getLong("aWall", 0L); val aEl = dev.getLong("aEl", 0L)
        if (aBoot == bootCount && aWall > 0 && el >= aEl) return aWall + (el - aEl)
        val wall = System.currentTimeMillis()
        dev.edit().putInt("aBoot", bootCount).putLong("aWall", wall).putLong("aEl", el).apply()
        return wall
    }

    private fun day(offset: Int = 0): String {
        val c = Calendar.getInstance(); c.timeInMillis = now(); c.add(Calendar.DAY_OF_YEAR, -offset)
        return SimpleDateFormat("yyyyMMdd", Locale.US).format(c.time)
    }
    private fun getI(k: String) = p.getInt(k, 0)
    private fun putI(k: String, v: Int) = p.edit().putInt(k, v).apply()

    fun startSession(pr: Profile) {
        settle()
        val t = now()
        val mins = maxOf(pr.minutes, pr.minLock).coerceIn(1, 21600)
        sessionProfile = pr.id; sessionStart = t; sessionEnd = t + mins * 60_000L
        cf = pr.cycleFocus; cb = pr.cycleBreak
        GuardService.start(ctx)
        BlockService.onSessionChanged()
    }
    fun sessionActive() = now() < sessionEnd
    fun phase(): Phase {
        val t = now()
        val total = maxOf(1L, sessionEnd - sessionStart)
        val left = maxOf(0L, sessionEnd - t)
        if (cf <= 0 || cb <= 0) return Phase(true, left, 1f - left.toFloat() / total)
        val f = cf * 60_000L; val b = cb * 60_000L
        val pos = (t - sessionStart) % (f + b)
        return if (pos < f) Phase(true, minOf(f - pos, left), pos.toFloat() / f)
        else Phase(false, minOf(f + b - pos, left), (pos - f).toFloat() / b)
    }
    fun endSession() {
        if (sessionEnd == 0L) return
        var ran = (minOf(now(), sessionEnd) - sessionStart) / 60_000
        if (cf > 0 && cb > 0) ran = ran * cf / (cf + cb)
        putI("focus_" + day(), getI("focus_" + day()) + ran.toInt())
        sessionStart = 0; sessionEnd = 0
        GuardService.stop(ctx)
        BlockService.onSessionChanged()
    }
    fun settle() { if (sessionEnd != 0L && now() >= sessionEnd) endSession() }

    /** One parachute per day, shared by every profile on this phone. Unused ones never carry over. */
    fun chuteReady() = dev.getString("chuteDay", "") != day()
    fun useChute() {
        dev.edit().putString("chuteDay", day()).apply()
        endSession()
    }

    /** True during a focus stretch: edits are locked and only the parachute ends the session. */
    fun lockedNow() = sessionActive() && phase().focus
    fun isHomePkg(pkg: String) = pkg in homePkgs

    // ---- stats ----
    fun focusToday() = getI("focus_" + day())
    fun blocksToday() = getI("blocks_" + day())
    fun addBlock() = putI("blocks_" + day(), blocksToday() + 1)
    fun streak(): Int {
        var i = if (focusToday() > 0) 0 else 1
        var n = 0
        while (i < 365 && getI("focus_" + day(i)) > 0) { n++; i++ }
        return n
    }

    // ---- blocking rules ----
    fun scheduleActive(pr: Profile): Boolean {
        if (!pr.schedOn) return false
        val c = Calendar.getInstance().apply { timeInMillis = now() }
        if (c.get(Calendar.DAY_OF_WEEK).toString() !in pr.schedDays) return false
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return if (pr.schedStart <= pr.schedEnd) m in pr.schedStart until pr.schedEnd else m >= pr.schedStart || m < pr.schedEnd
    }

    fun activeProfiles(): List<Profile> {
        val all = profiles(); val out = ArrayList<Profile>()
        if (sessionActive() && phase().focus) all.find { it.id == sessionProfile }?.let { out.add(it) }
        all.forEach { pr -> if (scheduleActive(pr) && out.none { it.id == pr.id }) out.add(pr) }
        return out
    }

    private val homePkgs by lazy {
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()
    }
    private val dialer by lazy {
        try { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage } catch (e: Exception) { null }
    }
    private val essentialPrefix = listOf(
        "com.android.systemui", "com.android.phone", "com.android.server.telecom",
        "com.android.incallui", "com.android.dialer", "com.google.android.dialer",
        "com.samsung.android.dialer", "com.android.emergency",
        "com.google.android.permissioncontroller", "com.android.permissioncontroller"
    )
    private val lockedInStrict = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.miui.packageinstaller",
        "com.oplus.appdetail",
        "com.coloros.safecenter",
        "com.miui.securitycenter",
        "com.huawei.systemmanager"
    )

    fun isStrictPkg(pkg: String) = pkg in lockedInStrict

    /** Apps that must always work: phone, system UI, keyboards, home screens and OpenBlock itself. */
    fun essential(pkg: String) = pkg == ctx.packageName || pkg == "android" || pkg.contains("inputmethod") ||
        pkg in homePkgs || pkg == dialer || essentialPrefix.any { pkg.startsWith(it) }

    /** Allowed to stay on screen during a locked session (safe apps + calls/keyboards + OpenBlock). */
    fun allowedWhileLocked(pkg: String): Boolean {
        if (pkg == ctx.packageName) return true
        if (strict && isStrictPkg(pkg)) return false
        if (pkg in homePkgs) return false
        if (essential(pkg)) return true
        return pkg in safe()
    }

    /** Why this app is blocked right now, or null if it can be used. */
    fun blockReason(pkg: String, @Suppress("UNUSED_PARAMETER") entered: Boolean): String? {
        if (strict && sessionActive() && isStrictPkg(pkg)) return "Locked during your session"
        if (essential(pkg)) return null
        val active = activeProfiles()
        if (active.isNotEmpty() && pkg !in safe()) return active.first().name
        return null
    }

    fun webBlocked(url: String): Boolean =
        activeProfiles().any { pr -> (pr.sites + pr.keywords).any { url.contains(it) } }

    fun muted(pkg: String): Boolean = !essential(pkg) && activeProfiles().any { pr ->
        pr.mute && pkg !in safe()
    }
}
