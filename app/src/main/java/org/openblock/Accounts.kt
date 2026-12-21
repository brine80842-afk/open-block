package org.openblock

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Local profiles with a PIN. PINs are salted and hashed with PBKDF2 (120k rounds) and never stored in clear.
 * Everything stays on this phone: each profile has its own settings, safe apps and stats.
 */
object Accounts {
    class Acc(val id: String, val name: String)

    private const val ITER = 120_000
    @Volatile var unlockedId: String? = null
    @Volatile var lastStop = 0L

    private fun dev(c: Context) = c.getSharedPreferences("ob_device", Context.MODE_PRIVATE)
    private fun arr(c: Context) = JSONArray(dev(c).getString("accounts", "[]"))

    fun list(c: Context): List<Acc> = arr(c).let { a ->
        (0 until a.length()).map { val o = a.getJSONObject(it); Acc(o.getString("id"), o.getString("name")) }
    }
    fun hasAny(c: Context) = arr(c).length() > 0
    /** The first profile reuses the original data file, so nothing is lost for existing installs. */
    fun currentId(c: Context): String = dev(c).getString("current", null) ?: "main"
    fun prefsName(id: String) = if (id == "main") "openblock2" else "openblock_$id"
    fun current(c: Context): Acc? = list(c).find { it.id == currentId(c) }
    fun setCurrent(c: Context, id: String) { dev(c).edit().putString("current", id).apply() }

    private fun hash(pin: String, salt: ByteArray): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITER, 256)
        val k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Base64.encodeToString(k, Base64.NO_WRAP)
    }

    /** Returns an error message, or null when the profile was created and selected. */
    fun create(c: Context, name: String, pin: String): String? {
        val n = name.trim()
        if (n.length < 2) return "Name needs at least 2 characters"
        if (pin.length < 4) return "PIN needs at least 4 characters"
        if (list(c).any { it.name.equals(n, true) }) return "That name is already taken"
        val a = arr(c)
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val id = if (a.length() == 0) "main" else UUID.randomUUID().toString().take(8)
        a.put(JSONObject().put("id", id).put("name", n)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP)).put("hash", hash(pin, salt)))
        dev(c).edit().putString("accounts", a.toString()).putString("current", id).apply()
        return null
    }

    fun lockoutLeft(c: Context, id: String): Long = maxOf(0L, dev(c).getLong("lock_$id", 0L) - System.currentTimeMillis())

    fun verify(c: Context, id: String, pin: String): Boolean {
        if (lockoutLeft(c, id) > 0) return false
        val a = arr(c)
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.getString("id") != id) continue
            val salt = Base64.decode(o.getString("salt"), Base64.NO_WRAP)
            val ok = MessageDigest.isEqual(hash(pin, salt).toByteArray(), o.getString("hash").toByteArray())
            val d = dev(c)
            if (ok) { d.edit().putInt("fails_$id", 0).apply(); return true }
            val fails = d.getInt("fails_$id", 0) + 1
            val e = d.edit().putInt("fails_$id", fails)
            if (fails >= 5) e.putLong("lock_$id", System.currentTimeMillis() + minOf(300, 15 shl (fails - 5).coerceAtMost(5)) * 1000L)
            e.apply()
            return false
        }
        return false
    }

    fun changePin(c: Context, id: String, old: String, new: String): String? {
        if (new.length < 4) return "New PIN needs at least 4 characters"
        if (!verify(c, id, old)) return "Current PIN is wrong"
        val a = arr(c)
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.getString("id") == id) {
                val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                o.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP)).put("hash", hash(new, salt))
            }
        }
        dev(c).edit().putString("accounts", a.toString()).apply()
        return null
    }

    fun delete(c: Context, id: String, pin: String): String? {
        if (!verify(c, id, pin)) return "PIN is wrong"
        val a = arr(c); val keep = JSONArray()
        for (i in 0 until a.length()) if (a.getJSONObject(i).getString("id") != id) keep.put(a.getJSONObject(i))
        c.deleteSharedPreferences(prefsName(id))
        val e = dev(c).edit().putString("accounts", keep.toString())
        if (keep.length() > 0) e.putString("current", keep.getJSONObject(0).getString("id")) else e.remove("current")
        e.apply()
        return null
    }
}
