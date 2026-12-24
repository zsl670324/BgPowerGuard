package app.bgpower

import android.os.Build

enum class Profile { MILD, STANDARD, STRICT }

object PowerActions {

    /** 生成某个应用的限制命令序列（不含批量全局操作） */
    fun profileCommands(pkg: String, profile: Profile, blockWakelock: Boolean = false): List<Array<String>> {
        ShellCommands.pkg(pkg)
        val cmds = ArrayList<Array<String>>()
        cmds += ShellCommands.appOpsSet(pkg, "RUN_IN_BACKGROUND", "ignore")
        cmds += ShellCommands.appOpsSet(pkg, "RUN_ANY_IN_BACKGROUND", "ignore")

        if (Build.VERSION.SDK_INT >= 35) {
            cmds += ShellCommands.setBgRestriction(
                pkg, if (profile == Profile.STRICT) "background_restricted" else "background_restricted"
            )
        } else {
            cmds += ShellCommands.setStandbyBucket(pkg, "rare")
        }

        if (profile == Profile.STANDARD || profile == Profile.STRICT) {
            cmds += ShellCommands.jobsCancel(pkg)
            cmds += ShellCommands.dozeWhitelistRemove(pkg)
            cmds += ShellCommands.forceStop(pkg)
        }

        if (profile == Profile.STRICT) {
            cmds += ShellCommands.setStandbyBucket(pkg, "restricted")
            cmds += ShellCommands.makeUidIdle(pkg)
        }
        if (blockWakelock || profile == Profile.STRICT) {
            cmds += ShellCommands.appOpsSet(pkg, "WAKE_LOCK", "ignore")
        }
        return cmds
    }

    /** 恢复单个应用到默认状态；wasWhitelisted 表示此前是否在用户 Doze 白名单中 */
    fun restoreCommands(pkg: String, wasWhitelisted: Boolean): List<Array<String>> {
        ShellCommands.pkg(pkg)
        val cmds = ArrayList<Array<String>>()
        cmds += ShellCommands.appOpsReset(pkg)
        cmds += ShellCommands.appOpsSet(pkg, "RUN_IN_BACKGROUND", "allow")
        cmds += ShellCommands.appOpsSet(pkg, "RUN_ANY_IN_BACKGROUND", "allow")
        cmds += ShellCommands.appOpsSet(pkg, "WAKE_LOCK", "allow")
        if (Build.VERSION.SDK_INT >= 35) {
            cmds += ShellCommands.setBgRestriction(pkg, "unrestricted")
        } else {
            cmds += ShellCommands.setStandbyBucket(pkg, "active")
        }
        cmds += ShellCommands.setStandbyBucket(pkg, "active")
        if (wasWhitelisted) cmds += ShellCommands.dozeWhitelistAdd(pkg)
        return cmds
    }

    /** 从耗电统计中挑出持续后台运行、不在保护名单且尚未限制的待处理应用 */
    fun recommend(
        apps: List<AppPower>,
        thirdParty: Set<String>,
        restricted: Set<String> = emptySet(),
        safe: Set<String> = emptySet()
    ): List<AppPower> {
        val excluded = Prefs.PROTECTED + safe
        return apps.filter { app ->
            app.packages.any { it !in excluded && it !in restricted } && app.suspicious
        }.sortedByDescending { it.wakelockMah + it.bgMah + it.fgsMah }
    }

    /** 一键优化：按应用应用标准策略 + 清理缓存进程 + 开启自适应省电 */
    fun smartCommands(
        pkgs: Collection<String>,
        removeWhitelist: Collection<String> = emptyList(),
        adaptivePowerSaver: Boolean = true,
        safe: Set<String> = emptySet()
    ): List<Array<String>> {
        val excluded = Prefs.PROTECTED + safe
        val cmds = ArrayList<Array<String>>()
        pkgs.filter { it !in excluded }.forEach { cmds += profileCommands(it, Profile.STANDARD) }
        removeWhitelist.filter { it !in excluded }.forEach { cmds += ShellCommands.dozeWhitelistRemove(it) }
        cmds += ShellCommands.killAll()
        if (adaptivePowerSaver) cmds += ShellCommands.adaptivePowerSaver(true)
        return cmds
    }
}
