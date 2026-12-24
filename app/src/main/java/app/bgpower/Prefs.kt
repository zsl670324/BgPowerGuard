package app.bgpower

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class LogEntry(val time: String, val text: String, val ok: Boolean)

/** 本应用自身不启动常驻后台服务，所有状态保存在轻量 SharedPreferences */
object Prefs {
    private const val NAME = "bgpower_prefs"
    private const val KEY_RESTRICTED = "restricted_pkgs"
    private const val KEY_LEVELS = "restricted_levels"
    private const val KEY_SAFE = "user_safe_pkgs"
    private const val KEY_ORIG_WHITELIST = "orig_whitelist"
    private const val KEY_LOG = "log"

    /** 不建议限制的核心包：电话、短信、闹钟、输入法、启动器、Shizuku 等 */
    val PROTECTED = setOf(
        "app.bgpower",
        "moe.shizuku.privileged.api",
        "com.rosan.dhizuku",
        "com.android.shell",
        "com.android.systemui",
        "com.android.phone",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.messaging",
        "com.google.android.apps.messaging",
        "com.android.deskclock",
        "com.google.android.deskclock",
        "com.android.settings",
        "com.android.launcher3",
        "com.motorola.launcher3",
        "com.google.android.inputmethod.latin",
        "com.android.providers.telephony",
        "com.android.providers.contacts",
        "com.android.providers.downloads",
        "com.android.vending",
        "com.google.android.gms",
        // 即时通讯与支付/网络刚需，避免一键优化造成消息延迟或断连
        "com.tencent.mm",
        "com.tencent.mobileqq",
        "org.thunderdog.challegram",
        "com.whatsapp",
        "com.eg.android.AlipayGphone",
        "hk.alipay.wallet",
        "app.hiddify.com",
        "com.bringyour.network",
        "com.tailscale.ipn",
        "com.huxiao.vpn",
        "com.motorola.cn.wallet",
        "com.lenovo.legionzone",
        // eSIM / eUICC / 漫游 / 虚拟 SIM 模块：限制后台可能导致无法下载或激活号码
        "com.google.android.euicc",
        "com.motorola.euiccmoto",
        "com.motoeuicc.envbypass",
        "com.motorola.msimsettings",
        "com.motorola.msimsettings.overlay",
        "com.moto.redteamobile.roaming",
        "com.redteamobile.virtual.softsim",
        "com.redbull.android.esim",
        "travel.eskimo.esim",
        "com.pccw.clubsim",
        "com.ctm",
        "com.qualcomm.simcontacts",
        "com.qualcomm.qti.remoteSimlockAuth",
        "com.android.simappdialog"
    )

    private fun sp(c: Context) = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun restricted(c: Context): Set<String> =
        sp(c).getStringSet(KEY_RESTRICTED, emptySet()) ?: emptySet()

    fun setRestricted(c: Context, pkgs: Set<String>) {
        sp(c).edit().putStringSet(KEY_RESTRICTED, pkgs).apply()
    }

    /** 记录每个应用的限制等级：mild / standard / strict；兼容旧版布尔集合 */
    fun levels(c: Context): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val raw = sp(c).getString(KEY_LEVELS, "") ?: ""
        if (raw.isNotBlank()) {
            try {
                val o = JSONObject(raw)
                o.keys().forEach { map[it] = o.optString(it, "standard") }
            } catch (_: Exception) {
            }
        }
        if (map.isEmpty()) {
            restricted(c).forEach { map[it] = "standard" }
        }
        return map
    }

    /** 用户手动添加的免限制白名单：一键优化 / 批量限制 / 单应用限制都会跳过 */
    fun safeList(c: Context): Set<String> =
        sp(c).getStringSet(KEY_SAFE, emptySet()) ?: emptySet()

    fun setSafeList(c: Context, pkgs: Set<String>) {
        sp(c).edit().putStringSet(KEY_SAFE, pkgs).apply()
    }

    fun toggleSafe(c: Context, pkg: String): Boolean {
        val s = safeList(c).toMutableSet()
        val added = s.add(pkg)
        if (!added) s.remove(pkg)
        setSafeList(c, s)
        return added
    }

    fun saveLevels(c: Context, map: Map<String, String>) {
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        sp(c).edit().putString(KEY_LEVELS, o.toString()).apply()
        setRestricted(c, map.keys)
    }

    fun setLevel(c: Context, pkg: String, level: String) {
        val m = levels(c).toMutableMap()
        m[pkg] = level
        saveLevels(c, m)
    }

    fun removeLevel(c: Context, pkg: String) {
        val m = levels(c).toMutableMap()
        m.remove(pkg)
        saveLevels(c, m)
    }

    fun markRestricted(c: Context, pkg: String, on: Boolean) {
        val s = restricted(c).toMutableSet()
        if (on) s.add(pkg) else s.remove(pkg)
        setRestricted(c, s)
    }

    /** 记录被本应用移除前的 Doze 白名单状态，便于一键恢复 */
    fun originalWhitelist(c: Context): Set<String> =
        sp(c).getStringSet(KEY_ORIG_WHITELIST, emptySet()) ?: emptySet()

    fun recordOriginalWhitelist(c: Context, pkgs: Collection<String>) {
        sp(c).edit().putStringSet(KEY_ORIG_WHITELIST, pkgs.toSet()).apply()
    }

    fun logs(c: Context): List<LogEntry> {
        val raw = sp(c).getString(KEY_LOG, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                LogEntry(o.optString("t"), o.optString("s"), o.optBoolean("ok"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun log(c: Context, text: String, ok: Boolean = true) {
        val list = logs(c).toMutableList()
        val t = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        list.add(0, LogEntry(t, text, ok))
        while (list.size > 120) list.removeAt(list.size - 1)
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("t", it.time).put("s", it.text).put("ok", it.ok))
        }
        sp(c).edit().putString(KEY_LOG, arr.toString()).apply()
    }

    fun clearLogs(c: Context) = sp(c).edit().putString(KEY_LOG, "[]").apply()
}
