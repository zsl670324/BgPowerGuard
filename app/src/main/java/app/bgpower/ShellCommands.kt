package app.bgpower

/**
 * 所有通过 Shizuku(shell uid 2000) 执行的命令都在这里构造与校验。
 * 服务端也做二次白名单校验，避免执行任意指令。
 */
object ShellCommands {
    private val pkgRegex = Regex("^[A-Za-z0-9_.]+$")
    private val standbyBuckets = setOf("active", "working_set", "frequent", "rare", "restricted")
    private val bgLevels = setOf(
        "unrestricted", "exempted", "adaptive_bucket", "restricted_bucket",
        "background_restricted", "hibernation"
    )
    private val appOps = setOf(
        "RUN_IN_BACKGROUND", "RUN_ANY_IN_BACKGROUND", "WAKE_LOCK",
        "START_FOREGROUND", "WIFI_SCAN", "BLUETOOTH_SCAN",
        "FINE_LOCATION", "COARSE_LOCATION", "VIBRATE"
    )
    private val opModes = setOf("allow", "ignore", "default", "deny")

    fun pkgSafe(p: String): Boolean = pkgRegex.matches(p)

    fun pkg(p: String): String {
        require(pkgRegex.matches(p)) { "非法包名: $p" }
        return p
    }

    fun forceStop(p: String) = arrayOf("am", "force-stop", pkg(p))
    fun kill(p: String) = arrayOf("am", "kill", pkg(p))
    fun killAll() = arrayOf("am", "kill-all")
    fun makeUidIdle(p: String) = arrayOf("am", "make-uid-idle", pkg(p))
    fun setStandbyBucket(p: String, bucket: String): Array<String> {
        require(bucket in standbyBuckets) { "非法 standby bucket: $bucket" }
        return arrayOf("am", "set-standby-bucket", pkg(p), bucket)
    }
    fun setBgRestriction(p: String, level: String): Array<String> {
        require(level in bgLevels) { "非法后台限制等级: $level" }
        // shell 下必须显式 --user 0，否则 userId=-2 会导致 "package not found"
        return arrayOf("am", "set-bg-restriction-level", "--user", "0", pkg(p), level)
    }
    fun getBgRestriction(p: String) =
        arrayOf("am", "get-bg-restriction-level", "--user", "0", pkg(p))

    fun appOpsSet(p: String, op: String, mode: String): Array<String> {
        require(op in appOps) { "不支持的 AppOps: $op" }
        require(mode in opModes) { "非法 AppOps 模式: $mode" }
        return arrayOf("appops", "set", pkg(p), op, mode)
    }
    fun appOpsGet(p: String) = arrayOf("appops", "get", pkg(p))
    fun appOpsReset(p: String) = arrayOf("appops", "reset", pkg(p))

    fun jobsCancel(p: String) = arrayOf("cmd", "jobscheduler", "cancel", pkg(p))
    fun jobsStop(p: String) = arrayOf("cmd", "jobscheduler", "stop", pkg(p))

    fun dozeWhitelist() = arrayOf("cmd", "deviceidle", "whitelist")
    fun dozeWhitelistAdd(p: String) = arrayOf("cmd", "deviceidle", "whitelist", "+${pkg(p)}")
    fun dozeWhitelistRemove(p: String) = arrayOf("cmd", "deviceidle", "whitelist", "-${pkg(p)}")
    fun dozeForceIdle(deep: Boolean = true) = arrayOf("cmd", "deviceidle", "force-idle", if (deep) "deep" else "light")
    fun dozeUnforce() = arrayOf("cmd", "deviceidle", "unforce")
    fun dozeState() = arrayOf("cmd", "deviceidle", "get", "deep")
    fun dozeEnabled() = arrayOf("cmd", "deviceidle", "enabled", "all")
    fun dozeEnable() = arrayOf("cmd", "deviceidle", "enable", "all")
    fun dozeDisable() = arrayOf("cmd", "deviceidle", "disable", "all")

    fun powerMode(low: Boolean) = arrayOf("cmd", "power", "set-mode", if (low) "1" else "0")
    fun adaptivePowerSaver(on: Boolean) =
        arrayOf("cmd", "power", "set-adaptive-power-saver-enabled", on.toString())

    fun batteryStats() = arrayOf("dumpsys", "batterystats")
    fun battery() = arrayOf("dumpsys", "battery")
    fun activityServices() = arrayOf("dumpsys", "activity", "services")
    fun deviceIdleDump() = arrayOf("dumpsys", "deviceidle")

    fun listPackagesThirdParty() = arrayOf("pm", "list", "packages", "-3")
    fun listPackagesWithUid() = arrayOf("pm", "list", "packages", "-U")

    /** 服务端二次校验：只放行上面这些明确的命令形态 */
    fun isAllowed(a: Array<String>): Boolean {
        if (a.isEmpty()) return false
        val validPkg = { s: String -> pkgRegex.matches(s) }
        return when (a[0]) {
            "am" -> when (a[1]) {
                "force-stop", "kill", "make-uid-idle" -> a.size == 3 && validPkg(a[2])
                "get-bg-restriction-level" ->
                    (a.size == 3 && validPkg(a[2])) ||
                    (a.size == 6 && a[2] == "--user" && a[3] == "0" && validPkg(a[4]))
                "kill-all" -> a.size == 2
                "set-standby-bucket" -> a.size == 4 && validPkg(a[2]) && a[3] in standbyBuckets
                "set-bg-restriction-level" ->
                    a.size == 6 && a[2] == "--user" && a[3] == "0" && validPkg(a[4]) && a[5] in bgLevels
                else -> false
            }
            "appops" -> when (a[1]) {
                "get", "reset" -> a.size == 3 && validPkg(a[2])
                "set" -> a.size == 5 && validPkg(a[2]) && a[3] in appOps && a[4] in opModes
                "query-op" -> a.size == 4 && a[2] in appOps && a[3] in opModes
                else -> false
            }
            "cmd" -> when (a.getOrNull(1)) {
                "deviceidle" -> when (a.getOrNull(2)) {
                    "whitelist" -> a.size == 3 ||
                        (a.size == 4 && (a[3].removePrefix("+").removePrefix("-")).let(validPkg) &&
                            (a[3].startsWith("+") || a[3].startsWith("-")))
                    "force-idle" -> a.size == 3 || (a.size == 4 && a[3] in setOf("light", "deep"))
                    "unforce", "motion" -> a.size == 3
                    "get" -> a.size == 3 || (a.size == 4 && a[3] in setOf("light", "deep", "force", "screen", "charging"))
                    "enabled", "enable", "disable" ->
                        a.size == 3 || (a.size == 4 && a[3] in setOf("light", "deep", "all"))
                    else -> false
                }
                "jobscheduler" -> when (a.getOrNull(2)) {
                    "cancel", "stop" -> a.size == 4 && validPkg(a[3])
                    else -> false
                }
                "power" -> when (a.getOrNull(2)) {
                    "set-mode" -> a.size == 4 && a[3] in setOf("0", "1")
                    "set-adaptive-power-saver-enabled" -> a.size == 4 && a[3] in setOf("true", "false")
                    else -> false
                }
                else -> false
            }
            "dumpsys" -> when (a.size) {
                2 -> a[1] in setOf("battery", "batterystats", "deviceidle", "appops")
                3 -> a[1] == "activity" && a[2] == "services"
                else -> false
            }
            "pm" -> when (a.size) {
                4 -> a[1] == "list" && a[2] == "packages" && a[3] in setOf("-3", "-U")
                5 -> a[1] == "list" && a[2] == "packages" &&
                    setOf(a[3], a[4]) == setOf("-3", "-U")
                else -> false
            }
            else -> false
        }
    }
}
