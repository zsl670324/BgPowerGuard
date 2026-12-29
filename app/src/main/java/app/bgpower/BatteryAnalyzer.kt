package app.bgpower

data class BatterySummary(
    val capacityMAh: Int = 0,
    val dischargeMAh: Int = 0,
    val screenOffDischargeMAh: Int = 0,
    val timeOnBattery: String = "",
    val timeScreenOff: String = "",
    val partialWakelock: String = "",
    val fullWakelock: String = "",
    val wifiScan: String = "",
    val computedDrain: Double = 0.0,
    val wakeupReasons: List<String> = emptyList(),
    val batteryLevel: Int = -1,
    val charging: Boolean = false
)

data class AppPower(
    val uid: Int,
    val packages: List<String>,
    val totalMah: Double,
    val fgMah: Double,
    val bgMah: Double,
    val fgsMah: Double,
    val wakelockMah: Double,
    val wakelockTime: String,
    val bgTime: String,
    val fgsTime: String,
    val screenMah: Double,
    val cpuMah: Double,
    val wifiMah: Double
) {
    val wakelockSec: Long get() = BatteryAnalyzer.parseDuration(wakelockTime)
    val bgSec: Long get() = BatteryAnalyzer.parseDuration(bgTime)
    val fgsSec: Long get() = BatteryAnalyzer.parseDuration(fgsTime)

    /** 息屏耗电/持续后台运行的判定 */
    val suspicious: Boolean
        get() = wakelockSec >= 60 || bgMah >= 5 || fgsSec >= 300 ||
            (wakelockMah >= 3) || (totalMah >= 20 && bgSec >= 60)

    val reasons: List<String>
        get() = buildList {
            if (wakelockSec >= 60) add("持有唤醒锁 ${BatteryAnalyzer.formatDuration(wakelockSec)}")
            if (bgMah >= 5) add("后台耗电 ${"%.1f".format(bgMah)} mAh / $bgTime")
            if (fgsSec >= 300) add("前台服务 $fgsTime")
            if (wakelockMah >= 3) add("唤醒锁耗电 ${"%.1f".format(wakelockMah)} mAh")
        }
}

object BatteryAnalyzer {

    private val uidLine = Regex("""^\s+UID u(\d+)a(\d+): ([\d.]+)""")
    private val sectionHeader = Regex("""^\s{2}[A-Z][A-Za-z ]+:$""")
    private val fgRe = Regex("""fg: ([\d.]+) \(([^)]+)\)""")
    private val bgRe = Regex("""bg: ([\d.]+) \(([^)]+)\)""")
    private val fgsRe = Regex("""fgs: ([\d.]+) \(([^)]+)\)""")
    private val wlRe = Regex("""wakelock=([\d.]+) \(([^)]+)\)""")
    private val screenRe = Regex("""(?:^|\s)screen=([\d.]+)""")
    private val cpuRe = Regex("""(?:^|\s)cpu=([\d.]+)""")
    private val wifiRe = Regex("""(?:^|\s)wifi=([\d.]+)""")

    fun parseDuration(s: String): Long {
        var ms = 0L
        for (m in Regex("""(\d+)\s*(ms|h|m|s)""").findAll(s)) {
            val n = m.groupValues[1].toLongOrNull() ?: continue
            ms += when (m.groupValues[2]) {
                "h" -> n * 3_600_000
                "m" -> n * 60_000
                "s" -> n * 1_000
                else -> n
            }
        }
        return ms / 1000
    }

    fun formatDuration(sec: Long): String = when {
        sec >= 3600 -> "${sec / 3600}h ${(sec % 3600) / 60}m"
        sec >= 60 -> "${sec / 60}m ${sec % 60}s"
        else -> "${sec}s"
    }

    private fun doubleOf(text: String, re: Regex, group: Int = 1): Double =
        re.find(text)?.groupValues?.get(group)?.toDoubleOrNull() ?: 0.0

    private fun strOf(text: String, re: Regex, group: Int = 2): String =
        re.find(text)?.groupValues?.get(group) ?: ""

    fun parsePackagesWithUid(text: String): Map<Int, List<String>> {
        val map = HashMap<Int, MutableList<String>>()
        for (line in text.lineSequence()) {
            val m = Regex("""package:(\S+)\s+uid:(\d+)""").find(line) ?: continue
            val fullUid = m.groupValues[2].toIntOrNull() ?: continue
            // pm 报的是 10xxx，batterystats 里是 u0axxx
            val uid = if (fullUid >= 10000) fullUid - 10000 else fullUid
            map.getOrPut(uid) { ArrayList() }.add(m.groupValues[1])
        }
        return map
    }

    fun parseThirdParty(text: String): List<String> =
        text.lineSequence().mapNotNull {
            it.removePrefix("package:").takeIf { p -> p.contains('.') && p.isNotBlank() }
        }.sorted().toList()

    fun parseSummary(
        batterystats: String,
        battery: String,
        uidMap: Map<Int, List<String>>
    ): Pair<BatterySummary, List<AppPower>> {
        val cap = Regex("""Estimated battery capacity: (\d+) mAh""").find(batterystats)
            ?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val discharge = Regex("""^\s*Discharge: (\d+) mAh""", RegexOption.MULTILINE)
            .find(batterystats)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val offDischarge = Regex("""Screen off discharge: (\d+) mAh""").find(batterystats)
            ?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val computed = Regex("""Computed drain: ([\d.]+)""").find(batterystats)
            ?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val summary = BatterySummary(
            capacityMAh = cap,
            dischargeMAh = discharge,
            screenOffDischargeMAh = offDischarge,
            timeOnBattery = Regex("""Time on battery: ([^\n]+)""").find(batterystats)
                ?.groupValues?.get(1)?.substringBefore(" realtime")?.trim() ?: "",
            timeScreenOff = Regex("""Time on battery screen off: ([^\n]+)""").find(batterystats)
                ?.groupValues?.get(1)?.substringBefore(" realtime")?.trim() ?: "",
            partialWakelock = Regex("""Total partial wakelock time: ([^\n]+)""").find(batterystats)
                ?.groupValues?.get(1)?.trim() ?: "",
            fullWakelock = Regex("""Total full wakelock time: ([^\n]+)""").find(batterystats)
                ?.groupValues?.get(1)?.trim() ?: "",
            wifiScan = Regex("""WiFi Scan time:\s+([^\n]+)""").find(batterystats)
                ?.groupValues?.get(1)?.trim() ?: "",
            computedDrain = computed,
            wakeupReasons = Regex("""^  Wakeup reason ([^\n]+)""", RegexOption.MULTILINE)
                .findAll(batterystats).take(6).map { it.groupValues[1].trim() }.toList(),
            // 上面已经 toList()，保持类型一致
            batteryLevel = Regex("""\blevel: (\d+)""").find(battery)
                ?.groupValues?.get(1)?.toIntOrNull() ?: -1,
            charging = Regex("""\b(AC|USB|Wireless) powered: true""").find(battery) != null
        )

        val apps = parseAppPower(batterystats, uidMap)
        return summary to apps
    }

    private fun parseAppPower(text: String, uidMap: Map<Int, List<String>>): List<AppPower> {
        val result = ArrayList<AppPower>()
        var inSection = false
        var uid = -1
        var total = 0.0
        val detail = StringBuilder()

        fun flush() {
            if (uid < 0) return
            val d = detail.toString()
            result.add(
                AppPower(
                    uid = uid,
                    packages = uidMap[uid] ?: emptyList(),
                    totalMah = total,
                    fgMah = doubleOf(d, fgRe),
                    bgMah = doubleOf(d, bgRe),
                    fgsMah = doubleOf(d, fgsRe),
                    wakelockMah = doubleOf(d, wlRe),
                    wakelockTime = strOf(d, wlRe),
                    bgTime = strOf(d, bgRe),
                    fgsTime = strOf(d, fgsRe),
                    screenMah = doubleOf(d, screenRe),
                    cpuMah = doubleOf(d, cpuRe),
                    wifiMah = doubleOf(d, wifiRe)
                )
            )
        }

        for (line in text.lineSequence()) {
            if (!inSection) {
                if (line.contains("Estimated power use (mAh)")) inSection = true
                continue
            }
            if (line.isBlank()) continue
            if (sectionHeader.matches(line)) break
            val m = uidLine.find(line)
            if (m != null) {
                flush()
                uid = m.groupValues[2].toIntOrNull() ?: -1
                total = m.groupValues[3].toDoubleOrNull() ?: 0.0
                detail.clear()
                detail.appendLine(line)
            } else if (uid >= 0 && line.startsWith(" ")) {
                detail.appendLine(line)
            }
        }
        flush()
        // 同一 UID 可能出现多条（多用户/分身），合并保留耗电最高一条，避免列表 key 重复崩溃
        return result.groupBy { it.uid }
            .map { (_, list) -> list.maxByOrNull { it.totalMah }!! }
            .sortedByDescending { it.totalMah }
    }

    /** 提取某个 UID 在 batterystats 中的详细唤醒锁 / 任务 / 服务信息 */
    fun uidDetail(batterystats: String, uid: Int): List<String> {
        val header = Regex("""^  u0a$uid:""")
        var found = false
        val out = ArrayList<String>()
        for (line in batterystats.lineSequence()) {
            if (!found) {
                if (header.matches(line)) found = true
                continue
            }
            if (Regex("""^  u\d+a\d+:""").matches(line)) break
            if (line.contains("Wake lock") || line.contains("Job ") || line.contains("Service ") ||
                line.contains("Sensor ") || line.contains("Wakeup alarm") ||
                line.contains("Fg Service for") || line.contains("Background for") ||
                line.contains("TOTAL wake") || line.contains("Wifi Scan")
            ) {
                out.add(line.trim())
                if (out.size >= 45) break
            }
        }
        return out
    }

    /** 解析 cmd deviceidle whitelist 输出，返回 user/system/system-excidle 三组包名 */
    fun parseWhitelist(text: String): Map<String, List<String>> {
        val res = HashMap<String, MutableList<String>>()
        for (line in text.lineSequence()) {
            val parts = line.split(",")
            if (parts.size >= 2 && parts[0] in setOf("user", "system", "system-excidle")) {
                res.getOrPut(parts[0]) { ArrayList() }.add(parts[1])
            }
        }
        return res
    }
}
