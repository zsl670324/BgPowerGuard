package app.bgpower

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.styropyr0.prismal.PrismalBackdrop
import com.styropyr0.prismal.sources.prismalGlassLayer
import com.styropyr0.prismal.sources.rememberPrismalGlassLayer

data class Palette(
    val green: Color,
    val amber: Color,
    val red: Color,
    val blue: Color,
    val okCard: Color,
    val warnCard: Color,
    val tagBg: Color,
    val tagText: Color,
    val restrictedBg: Color,
    val restrictedText: Color
)

@Composable
fun appPalette(): Palette = if (isSystemInDarkTheme()) {
    Palette(
        green = Color(0xFF66BB6A), amber = Color(0xFFFFB74D), red = Color(0xFFEF5350),
        blue = Color(0xFF64B5F6), okCard = Color(0xFF17331F), warnCard = Color(0xFF2C2018),
        tagBg = Color(0xFF4A2E16), tagText = Color(0xFFFFCC80),
        restrictedBg = Color(0xFF1B4D2E), restrictedText = Color(0xFF81C784)
    )
} else {
    Palette(
        green = Color(0xFF1B5E20), amber = Color(0xFF9A5B00), red = Color(0xFFB71C1C),
        blue = Color(0xFF0D47A1), okCard = Color(0xFFE8F5E9), warnCard = Color(0xFFFFF3E0),
        tagBg = Color(0xFFFFE0B2), tagText = Color(0xFF8D4E00),
        restrictedBg = Color(0xFFE8F5E9), restrictedText = Color(0xFF1B5E20)
    )
}

sealed class UpdateState {
    object Idle : UpdateState()
    object Checking : UpdateState()
    data class Available(val info: ReleaseInfo) : UpdateState()
    data class Downloading(val progress: Int, val text: String) : UpdateState()
    data class Failed(val error: String) : UpdateState()
}

data class ConfirmState(
    val title: String,
    val desc: String,
    val commands: List<Array<String>>,
    val after: (Int, Int) -> Unit = { _, _ -> }
)

/** UI 状态与操作逻辑（无后台常驻服务，所有操作由用户触发） */
class GuardVm(val ctx: Context) {
    var shizuku by mutableStateOf(PowerBridge.state())
    var uid by mutableIntStateOf(-1)
    var tab by mutableIntStateOf(0)
    var summary by mutableStateOf(BatterySummary())
    var apps by mutableStateOf(emptyList<AppPower>())
    var thirdParty by mutableStateOf(emptyList<String>())
    var uidMap by mutableStateOf(emptyMap<Int, List<String>>())
    var whitelist by mutableStateOf(emptyMap<String, List<String>>())
    var labels by mutableStateOf(emptyMap<String, String>())
    var restricted by mutableStateOf(Prefs.restricted(ctx))
    var levels by mutableStateOf(Prefs.levels(ctx))
    var safePkgs by mutableStateOf(Prefs.safeList(ctx))
    var dozeInput by mutableStateOf("")
    var safeInput by mutableStateOf("")
    var logs by mutableStateOf(Prefs.logs(ctx))
    var busy by mutableStateOf(false)
    var msg by mutableStateOf("")
    var lastAction by mutableStateOf("")
    var updateState by mutableStateOf<UpdateState>(UpdateState.Idle)
    var lastRefreshAt by mutableLongStateOf(0L)
    var selected by mutableStateOf(emptySet<String>())
    var search by mutableStateOf("")
    var sortByDrain by mutableStateOf(true)
    var detail by mutableStateOf<AppPower?>(null)
    var detailLines by mutableStateOf(emptyList<String>())
    var detailStatus by mutableStateOf("")
    var confirm by mutableStateOf<ConfirmState?>(null)

    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val listener: (ShizukuState) -> Unit = { s ->
        val was = shizuku
        shizuku = s
        uid = PowerBridge.uid()
        if (s == ShizukuState.READY && was != ShizukuState.READY && apps.isEmpty()) {
            uiHandler.postDelayed({ refresh() }, 300)
        }
    }

    fun onStart() {
        PowerBridge.init(ctx)
        PowerBridge.addStateListener(listener)
        uid = PowerBridge.uid()
        uiHandler.postDelayed({ refresh() }, 300)
        uiHandler.postDelayed({ checkUpdate(manual = false) }, 1200)
    }

    fun onStop() = PowerBridge.removeStateListener(listener)

    /** 从后台回到前台时自动刷新（距上次刷新超过 4 秒才执行，避免重复） */
    fun onForeground() {
        if (System.currentTimeMillis() - lastRefreshAt > 4000) refresh()
        checkUpdate(manual = false)
    }

    fun checkUpdate(manual: Boolean = true) {
        updateState = UpdateState.Checking
        UpdateManager.checkUpdate { info, err ->
            when {
                err != null -> {
                    updateState = UpdateState.Failed(err)
                    if (manual) msg = err
                }
                info == null -> {
                    updateState = UpdateState.Idle
                    if (manual) msg = "当前已是最新版本 v${BuildConfig.VERSION_NAME}"
                }
                info.newer -> updateState = UpdateState.Available(info)
                else -> {
                    updateState = UpdateState.Idle
                    if (manual) msg = "当前已是最新版本 v${BuildConfig.VERSION_NAME}"
                }
            }
        }
    }

    fun downloadUpdate(info: ReleaseInfo) {
        updateState = UpdateState.Downloading(0, "正在准备下载…")
        UpdateManager.downloadAndInstall(ctx, info) { pct, text ->
            updateState = UpdateState.Downloading(pct, text)
            if (pct < 0) msg = text
        }
    }

    val ready: Boolean get() = shizuku == ShizukuState.READY

    fun label(pkg: String): String = labels[pkg] ?: pkg

    fun drainOf(pkg: String): AppPower? = apps.firstOrNull { pkg in it.packages }

    fun powerOf(pkg: String): Double = drainOf(pkg)?.totalMah ?: 0.0

    fun suspiciousOf(pkg: String): Boolean = drainOf(pkg)?.suspicious == true

    fun levelOf(pkg: String): String? = levels[pkg]

    fun isSafe(pkg: String): Boolean = pkg in Prefs.PROTECTED || pkg in safePkgs

    /** 手动加入 / 移出免限制白名单 */
    fun toggleSafe(pkg: String) {
        if (!ShellCommands.pkgSafe(pkg)) { msg = "包名格式不正确"; return }
        val added = Prefs.toggleSafe(ctx, pkg)
        safePkgs = Prefs.safeList(ctx)
        val text = if (added) "已将 $pkg 加入免限制白名单（一键优化不会触碰）"
        else "已将 $pkg 移出免限制白名单"
        msg = text
        Prefs.log(ctx, text)
    }

    /** 手动把应用加入系统 Doze 白名单 */
    fun addDozeWhitelist(raw: String) {
        val pkg = raw.trim()
        if (!ShellCommands.pkgSafe(pkg)) { msg = "请输入正确的包名（如 com.example.app）"; return }
        showConfirm(
            "加入 Doze 白名单",
            "允许 $pkg 在息屏深度休眠时保持后台运行，可能增加耗电。",
            listOf(ShellCommands.dozeWhitelistAdd(pkg))
        ) { ok, fail ->
            if (ok > 0 && fail == 0) dozeInput = ""
        }
    }

    fun userWhitelist(): Set<String> = whitelist["user"]?.toSet() ?: emptySet()

    fun originalWhitelist(): Set<String> = Prefs.originalWhitelist(ctx)

    private fun sequence(
        steps: List<((() -> Unit) -> Unit)>,
        done: () -> Unit
    ) {
        fun next(i: Int) {
            if (i >= steps.size) done() else steps[i] { next(i + 1) }
        }
        next(0)
    }

    fun refresh() {
        if (!ready) {
            msg = "Shizuku 未就绪：请先启动 Shizuku 并授权本应用"
            return
        }
        busy = true
        msg = "正在读取耗电与后台状态…"
        var diag = ""
        var bat = ""
        var uidOut = ""
        var third = ""
        var wlOut = ""
        sequence(
            listOf(
                { next -> PowerBridge.diagnostics { diag = it; next() } },
                { next -> PowerBridge.exec(ShellCommands.battery()) { bat = it.out; next() } },
                { next -> PowerBridge.exec(ShellCommands.listPackagesWithUid()) { uidOut = it.out; next() } },
                { next -> PowerBridge.exec(ShellCommands.listPackagesThirdParty()) { third = it.out; next() } },
                { next -> PowerBridge.exec(ShellCommands.dozeWhitelist()) { wlOut = it.out; next() } }
            )
        ) {
            val um = BatteryAnalyzer.parsePackagesWithUid(uidOut)
            val (s, a) = BatteryAnalyzer.parseSummary(diag, bat, um)
            val tp = BatteryAnalyzer.parseThirdParty(third)
            val wl = BatteryAnalyzer.parseWhitelist(wlOut)
            uidMap = um
            summary = s
            apps = a
            thirdParty = tp
            whitelist = wl
            restricted = Prefs.restricted(ctx)
            levels = Prefs.levels(ctx)
            safePkgs = Prefs.safeList(ctx)
            labels = buildLabels(tp + um.values.flatten() + wl.values.flatten())
            uid = PowerBridge.uid()
            busy = false
            lastRefreshAt = System.currentTimeMillis()
            msg = "已刷新 · ${a.size} 个 UID / ${tp.size} 个第三方应用 · 待处理 " +
                "${PowerActions.recommend(a, tp.toSet(), restricted, safePkgs).size} 个"
        }
    }

    private fun buildLabels(pkgs: Collection<String>): Map<String, String> {
        val pm = ctx.packageManager
        return pkgs.distinct().associateWith { p ->
            try {
                pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString()
            } catch (_: Throwable) {
                p
            }
        }
    }

    fun showConfirm(title: String, desc: String, commands: List<Array<String>>, after: (Int, Int) -> Unit = { _, _ -> }) {
        confirm = ConfirmState(title, desc, commands, after)
    }

    fun executeConfirmed() {
        val c = confirm ?: return
        confirm = null
        // 记录即将被移出 Doze 白名单的包，便于「恢复」
        val removed = c.commands.mapNotNull { a ->
            if (a.size == 4 && a[0] == "cmd" && a[1] == "deviceidle" &&
                a[2] == "whitelist" && a[3].startsWith("-")) a[3].removePrefix("-") else null
        }
        if (removed.isNotEmpty()) {
            Prefs.recordOriginalWhitelist(ctx, Prefs.originalWhitelist(ctx) + removed)
        }
        busy = true
        msg = "正在执行 ${c.commands.size} 条指令…"
        PowerBridge.execBatch(c.commands) { results ->
            val ok = results.count { it.ok }
            val fail = results.size - ok
            val summaryText = "${c.title}：成功 $ok / ${results.size}" +
                if (fail > 0) "（失败示例：${results.firstOrNull { !it.ok }?.out?.take(80)}）" else ""
            Prefs.log(ctx, summaryText, fail == 0)
            logs = Prefs.logs(ctx)
            msg = summaryText
            lastAction = summaryText
            busy = false
            c.after(ok, fail)
            refresh()
        }
    }

    fun applyProfile(pkgs: Collection<String>, profile: Profile, onlySelected: Boolean = false) {
        val list = pkgs.filter { ShellCommands.pkgSafe(it) && !isSafe(it) }.distinct()
        if (list.isEmpty()) { msg = "所选应用均在保护/白名单中，未执行限制"; return }
        val cmds = list.flatMap { PowerActions.profileCommands(it, profile) }
        val names = list.joinToString("、") { label(it) }
        showConfirm(
            "应用${profileName(profile)}限制",
            "目标应用：$names\n共 ${list.size} 个应用、${cmds.size} 条系统指令。" +
                "\n限制后应用仍可手动打开；可在「应用管控」中恢复。",
            cmds
        ) { ok, fail ->
            val lv = Prefs.levels(ctx).toMutableMap()
            if (fail == 0) list.forEach { lv[it] = profile.name.lowercase() }
            else if (ok > 0) list.forEach { lv.putIfAbsent(it, profile.name.lowercase()) }
            Prefs.saveLevels(ctx, lv)
            levels = lv
            restricted = lv.keys
            if (onlySelected) selected = emptySet()
        }
    }

    fun restore(pkgs: Collection<String>) {
        val wl = userWhitelist() + Prefs.originalWhitelist(ctx)
        val cmds = pkgs.filter { ShellCommands.pkgSafe(it) }
            .flatMap { PowerActions.restoreCommands(it, it in wl) }
        if (cmds.isEmpty()) return
        showConfirm(
            "恢复应用默认后台行为",
            "将清除本应用设置的 AppOps / 后台限制 / Doze 白名单变更：\n" +
                pkgs.joinToString("、") { label(it) },
            cmds
        ) { _, _ ->
            val lv = Prefs.levels(ctx).toMutableMap()
            pkgs.forEach { lv.remove(it) }
            Prefs.saveLevels(ctx, lv)
            levels = lv
            restricted = lv.keys
            selected = emptySet()
        }
    }

    fun forceStop(pkg: String) {
        val cmds = listOf(ShellCommands.forceStop(pkg), ShellCommands.jobsCancel(pkg))
        showConfirm("强制停止", "立即停止 ${label(pkg)} 的全部进程、服务与定时任务。\n下次手动打开应用后恢复运行。", cmds)
    }

    fun smartOptimize() {
        val excluded = Prefs.PROTECTED + safePkgs
        val rec = PowerActions.recommend(apps, thirdParty.toSet(), restricted, safePkgs)
            .mapNotNull { it.packages.firstOrNull { p -> p !in excluded && p !in restricted } }
        val cmds = PowerActions.smartCommands(rec, userWhitelist() - excluded, safe = safePkgs)
        if (rec.isEmpty()) { msg = "当前没有待处理的后台耗电应用（白名单已排除）"; return }
        showConfirm(
            "一键省电优化",
            "将限制以下高耗电应用的后台活动、清理缓存进程并开启自适应省电：\n" +
                rec.take(20).joinToString("、") { label(it) } +
                (if (rec.size > 20) " 等 ${rec.size} 个" else "") +
                "\n共 ${cmds.size} 条指令；已排除电话/短信/闹钟/输入法等核心应用。",
            cmds
        ) { _, _ ->
            val lv = Prefs.levels(ctx).toMutableMap()
            rec.forEach { lv[it] = "standard" }
            Prefs.saveLevels(ctx, lv)
            levels = lv
            restricted = lv.keys
        }
    }

    fun runSystem(title: String, desc: String, cmds: List<Array<String>>) {
        showConfirm(title, desc, cmds)
    }

    fun openDetail(app: AppPower) {
        detail = app
        detailLines = listOf("正在读取 ${label(app.packages.firstOrNull() ?: "")} 明细…")
        detailStatus = ""
        PowerBridge.uidReport(app.uid) { text ->
            detailLines = text.lineSequence().filter { it.isNotBlank() }.take(40).toList()
                .ifEmpty { listOf("该 UID 近期无明显唤醒锁 / 任务记录") }
        }
        val pkg = app.packages.firstOrNull()
        if (pkg != null) {
            PowerBridge.execBatch(listOf(ShellCommands.appOpsGet(pkg), ShellCommands.getBgRestriction(pkg))) { rs ->
                val ops = rs[0].out.lineSequence().filter {
                    it.contains("RUN_IN_BACKGROUND") || it.contains("RUN_ANY_IN_BACKGROUND") ||
                        it.contains("WAKE_LOCK") || it.contains("START_FOREGROUND")
                }.joinToString("  |  ") { it.trim() }
                detailStatus = "后台限制等级：${rs[1].out.trim()}\n$ops"
            }
        }
    }
}

fun profileName(p: Profile) = when (p) {
    Profile.MILD -> "温和"
    Profile.STANDARD -> "标准"
    Profile.STRICT -> "严格"
}

fun levelName(level: String?) = when (level) {
    "mild" -> "温和"
    "strict" -> "严格"
    else -> "标准"
}

fun levelTag(level: String?) = "已限制·${levelName(level)}"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 崩溃留痕：写入操作日志，下次打开可在「操作日志」看到原因
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                Prefs.log(applicationContext, "崩溃：${e.javaClass.simpleName}: ${e.message}", ok = false)
            } catch (_: Exception) { }
            prevHandler?.uncaughtException(t, e)
        }
        PowerBridge.init(application)
        // 状态栏图标颜色随浅色/深色主题切换
        val dark = resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
            .isAppearanceLightStatusBars = !dark
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
            .isAppearanceLightNavigationBars = !dark
        setContent {
            // 浅色 / 深色随系统自动切换
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    GuardScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuardScreen() {
    val ctx = LocalContext.current
    val vm = remember { GuardVm(ctx.applicationContext) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        vm.onStart()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onForeground()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.onStop()
        }
    }

    val pal = appPalette()
    val backdrop = rememberPrismalGlassLayer()
    val tabs = listOf("耗电诊断", "应用管控", "系统策略", "操作日志")
    Box(Modifier.fillMaxSize()) {
    GlassBackground(Modifier.fillMaxSize().prismalGlassLayer(backdrop))
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            Column {
                TopAppBar(
                    colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent
                    ),
                    title = {
                        Column {
                            Text("联想省电管家", fontWeight = FontWeight.Bold)
                            Text(
                                when (vm.shizuku) {
                                    ShizukuState.READY -> "Shizuku 已授权 · shell uid ${vm.uid}"
                                    ShizukuState.NEED_PERMISSION -> "Shizuku 待授权"
                                    ShizukuState.NOT_RUNNING -> "Shizuku 未启动"
                                },
                                fontSize = 11.sp,
                                color = if (vm.ready) pal.green else pal.amber
                            )
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = { vm.checkUpdate(true) },
                            enabled = vm.updateState !is UpdateState.Checking &&
                                vm.updateState !is UpdateState.Downloading
                        ) { Text("更新") }
                        TextButton(onClick = { vm.refresh() }, enabled = vm.ready && !vm.busy) {
                            Text("刷新")
                        }
                    }
                )
                TabRow(
                    selectedTabIndex = vm.tab,
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    tabs.forEachIndexed { i, t ->
                        Tab(selected = vm.tab == i, onClick = {
                            vm.tab = i
                            if (i == 3) vm.logs = Prefs.logs(vm.ctx)
                        }, text = { Text(t) })
                    }
                }
            }
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (vm.busy) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(vm.msg, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                if (vm.lastAction.isNotBlank()) {
                    Text(vm.lastAction, fontSize = 12.sp,
                        color = if (vm.lastAction.contains("含失败") || vm.lastAction.contains("失败")) pal.amber else pal.green,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 2.dp))
                }
                if (vm.msg.isNotBlank()) {
                    Text(vm.msg, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            when (vm.tab) {
                0 -> DiagnosticsTab(vm, backdrop)
                1 -> AppsTab(vm, backdrop)
                2 -> SystemTab(vm, backdrop)
                3 -> LogsTab(vm, backdrop)
            }
        }
    }
    }

    vm.detail?.let { DetailDialog(vm, it, backdrop) }
    vm.confirm?.let { c -> ConfirmDialog(c, vm, backdrop) }
    UpdateDialog(vm, backdrop)
}

@Composable
fun UpdateDialog(vm: GuardVm, backdrop: PrismalBackdrop) {
    when (val st = vm.updateState) {
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = { vm.updateState = UpdateState.Idle },
            title = { Text("发现新版本 v${st.info.versionName}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("当前版本 v${BuildConfig.VERSION_NAME} · 来源 GitHub Releases", fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    if (st.info.notes.isNotBlank()) {
                        Text("更新说明：\n${st.info.notes}", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                GlassActionButton(text = "下载并安装", backdrop = backdrop,
                    onClick = { vm.downloadUpdate(st.info) })
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        vm.ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(st.info.htmlUrl)))
                    }) { Text("网页") }
                    TextButton(onClick = { vm.updateState = UpdateState.Idle }) { Text("稍后") }
                }
            }
        )
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("正在下载新版本") },
            text = {
                Column {
                    Text(st.text, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    if (st.progress >= 0) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { st.progress / 100f }, modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { vm.updateState = UpdateState.Idle }) { Text("后台下载") }
            }
        )
        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = { vm.updateState = UpdateState.Idle },
            title = { Text("检查更新失败") },
            text = { Text(st.error, fontSize = 12.sp) },
            confirmButton = { TextButton(onClick = { vm.updateState = UpdateState.Idle }) { Text("知道了") } }
        )
        else -> Unit
    }
}

@Composable
fun ShizukuCard(vm: GuardVm, backdrop: PrismalBackdrop) {
    val pal = appPalette()
    GlassCard(backdrop, tint = if (vm.ready) pal.okCard else pal.warnCard) {
        Column(Modifier.padding(14.dp)) {
            Text(
                when (vm.shizuku) {
                    ShizukuState.READY -> "Shizuku 已连接（uid ${vm.uid}）"
                    ShizukuState.NEED_PERMISSION -> "Shizuku 已运行，但尚未授权本应用"
                    ShizukuState.NOT_RUNNING -> "未检测到 Shizuku 服务"
                },
                fontWeight = FontWeight.Bold,
                color = if (vm.ready) pal.green else pal.amber
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (vm.ready)
                    "可读取系统耗电明细并执行后台限制。本应用不含常驻后台服务。"
                else
                    "请先打开 Shizuku（通过无线调试或电脑 adb 启动），然后点击下方按钮授权。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!vm.ready) {
                Spacer(Modifier.height(8.dp))
                Row {
                    Button(onClick = { vm.shizuku = PowerBridge.state(); PowerBridge.requestPermission() }) {
                        Text("请求 Shizuku 授权")
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { vm.shizuku = PowerBridge.state(); vm.refresh() }) { Text("重新检测") }
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(vertical = 8.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InfoCard(vm: GuardVm, backdrop: PrismalBackdrop) {
    val pal = appPalette()
    val s = vm.summary
    GlassCard(backdrop) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("本次放电统计", fontWeight = FontWeight.Bold)
                Text(
                    "${if (s.batteryLevel >= 0) "${s.batteryLevel}% " else ""}${if (s.charging) "充电中" else "电池供电"}",
                    color = if (s.charging) pal.green else pal.amber, fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatChip("估算容量", "${s.capacityMAh} mAh")
                StatChip("累计放电", "${s.dischargeMAh} mAh")
                StatChip("息屏放电", "${s.screenOffDischargeMAh} mAh")
                StatChip("息屏时长", s.timeScreenOff.ifBlank { "-" })
                StatChip("部分唤醒锁", s.partialWakelock.ifBlank { "-" })
                StatChip("WiFi 扫描", s.wifiScan.ifBlank { "-" })
                StatChip("在电时长", s.timeOnBattery.ifBlank { "-" })
            }
        }
    }
}

@Composable
fun StatChip(label: String, value: String) {
    val dark = isSystemInDarkTheme()
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.12f else 0.28f),
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(
            0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (dark) 0.18f else 0.24f)
        )
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun DiagnosticsTab(vm: GuardVm, backdrop: PrismalBackdrop) {
    val pal = appPalette()
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 48.dp)
    ) {
        item { ShizukuCard(vm, backdrop) }
        item { InfoCard(vm, backdrop) }
        item {
            val suspects = PowerActions.recommend(vm.apps, vm.thirdParty.toSet(), vm.restricted, vm.safePkgs)
            val already = vm.restricted.size
            GlassCard(backdrop, tint = pal.warnCard) {
                Column(Modifier.padding(12.dp)) {
                    Text("后台耗电诊断", fontWeight = FontWeight.Bold, color = pal.amber)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "待处理 ${suspects.size} 个 · 已限制 $already 个。" +
                            "判定依据：息屏唤醒锁≥60s、后台 CPU/电量异常或长时间前台服务。" +
                            "耗电排行是本次充电累计历史，限制后旧数据不会清零，但会阻止新的后台唤醒。",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    GlassActionButton(
                        text = if (suspects.isEmpty()) "全部候选已处理" else "一键优化后台耗电（${suspects.size} 个候选）",
                        backdrop = backdrop,
                        enabled = vm.ready && suspects.isNotEmpty(),
                        onClick = { vm.smartOptimize() }
                    )
                }
            }
        }
        item { SectionTitle("耗电排行（Top 20）") }
        itemsIndexed(vm.apps.take(20), key = { i, app -> "${app.uid}-$i" }) { _, app ->
            PowerRow(
                title = app.packages.firstOrNull()?.let { vm.label(it) } ?: "UID u0a${app.uid}",
                sub = app.packages.joinToString(", ").ifBlank { "u0a${app.uid}" },
                right = "%.1f mAh".format(app.totalMah),
                tags = app.reasons,
                highlight = app.suspicious,
                onClick = { vm.openDetail(app) },
                actionLabel = app.packages.firstOrNull { it in vm.restricted }
                    ?.let { levelTag(vm.levelOf(it)) } ?: "限制",
                actionEnabled = vm.ready && app.packages.any { !vm.isSafe(it) },
                onAction = {
                    val pkg = app.packages.firstOrNull { !vm.isSafe(it) } ?: return@PowerRow
                    vm.applyProfile(listOf(pkg), Profile.STANDARD)
                },
                backdrop = backdrop
            )
        }
        if (vm.summary.wakeupReasons.isNotEmpty()) {
            item { SectionTitle("主要系统唤醒原因") }
            items(vm.summary.wakeupReasons) { r ->
                Text("· ${r.take(140)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PowerRow(
    title: String,
    sub: String,
    right: String,
    tags: List<String>,
    highlight: Boolean,
    onClick: () -> Unit,
    actionLabel: String? = null,
    actionEnabled: Boolean = true,
    onAction: () -> Unit = {},
    backdrop: PrismalBackdrop
) {
    GlassCard(backdrop, onClick = onClick) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(sub, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(
                    modifier = Modifier.padding(start = 8.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(right, fontWeight = FontWeight.Bold,
                        color = if (highlight) appPalette().amber else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1)
                    if (actionLabel != null) {
                        TextButton(
                            onClick = onAction,
                            enabled = actionEnabled,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text(actionLabel, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
            if (tags.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tags.take(3).forEach {
                        GlassChip(it, color = appPalette().amber)
                    }
                }
            }
        }
    }
}

@Composable
fun AppsTab(vm: GuardVm, backdrop: PrismalBackdrop) {
    val pal = appPalette()
    val third = vm.thirdParty
    val wl = vm.userWhitelist()
    val filtered = third.filter {
        vm.search.isBlank() || it.contains(vm.search, true) || vm.label(it).contains(vm.search, true)
    }.let { list ->
        if (vm.sortByDrain) list.sortedByDescending { vm.powerOf(it) }
        else list.sortedBy { vm.label(it) }
    }
    val coreProtected = Prefs.PROTECTED

    Column {
        OutlinedTextField(
            value = vm.search,
            onValueChange = { vm.search = it },
            label = { Text("搜索应用名或包名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = vm.sortByDrain, onClick = { vm.sortByDrain = true }, label = { Text("按耗电") })
            FilterChip(selected = !vm.sortByDrain, onClick = { vm.sortByDrain = false }, label = { Text("按名称") })
            TextButton(onClick = {
                val candidates = filtered.filter { it !in Prefs.PROTECTED }.toSet()
                vm.selected = if (vm.selected == candidates) emptySet() else candidates
            }) { Text(if (vm.selected.isNotEmpty()) "取消全选" else "全选候选") }
        }
        if (vm.selected.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassActionButton(
                    text = "批量限制 (${vm.selected.size})",
                    backdrop = backdrop,
                    onClick = { vm.applyProfile(vm.selected, Profile.STANDARD, true) }
                )
                OutlinedButton(onClick = { vm.restore(vm.selected) }) { Text("恢复") }
            }
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered, key = { it }) { pkg ->
                val app = vm.drainOf(pkg)
                val isRestricted = pkg in vm.restricted
                val level = vm.levelOf(pkg)
                val isWhite = pkg in wl
                val isProtected = vm.isSafe(pkg)
                val isCore = pkg in coreProtected
                val inUserSafe = pkg in vm.safePkgs
                GlassCard(backdrop) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = pkg in vm.selected, onCheckedChange = { on ->
                            vm.selected = if (on) vm.selected + pkg else vm.selected - pkg
                        }, enabled = !isProtected)
                        Column(Modifier.weight(1f)) {
                            Text(vm.label(pkg), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                pkg + " · " + "%.1f mAh".format(vm.powerOf(pkg)) +
                                    (if (isWhite) " · Doze白名单" else "") +
                                    (if (inUserSafe) " · 免限制白名单" else "") +
                                    (if (isRestricted) " · ${levelTag(level)}" else ""),
                                fontSize = 10.sp,
                                color = if (isWhite) pal.amber else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (app != null) {
                            TextButton(onClick = { vm.openDetail(app) }) { Text("详情", fontSize = 11.sp) }
                        }
                        TextButton(onClick = { vm.forceStop(pkg) }, enabled = vm.ready && !isProtected) {
                            Text("强停", fontSize = 11.sp)
                        }
                    }
                    if (isRestricted || !isProtected || inUserSafe) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (inUserSafe) {
                                TextButton(onClick = { vm.toggleSafe(pkg) }) {
                                    Text("移出白名单", fontSize = 11.sp)
                                }
                            }
                            if (isRestricted) {
                                GlassChip(levelTag(level), color = pal.green, fontSize = 11.sp)
                                if (!isProtected && level != "strict") {
                                    OutlinedButton(onClick = { vm.applyProfile(listOf(pkg), Profile.STRICT) }, enabled = vm.ready) {
                                        Text("升级严格", fontSize = 11.sp)
                                    }
                                }
                                TextButton(onClick = { vm.restore(listOf(pkg)) }, enabled = vm.ready) {
                                    Text("恢复", fontSize = 11.sp)
                                }
                            } else {
                                OutlinedButton(onClick = { vm.applyProfile(listOf(pkg), Profile.MILD) }, enabled = vm.ready) {
                                    Text("温和", fontSize = 11.sp)
                                }
                                GlassActionButton(
                                    text = "标准限制",
                                    backdrop = backdrop,
                                    enabled = vm.ready,
                                    onClick = { vm.applyProfile(listOf(pkg), Profile.STANDARD) }
                                )
                                OutlinedButton(onClick = { vm.applyProfile(listOf(pkg), Profile.STRICT) }, enabled = vm.ready) {
                                    Text("严格", fontSize = 11.sp)
                                }
                                if (isWhite) {
                                    TextButton(onClick = { vm.restore(listOf(pkg)) }, enabled = vm.ready) {
                                        Text("恢复", fontSize = 11.sp)
                                    }
                                }
                                if (!inUserSafe) {
                                    TextButton(onClick = { vm.toggleSafe(pkg) }) {
                                        Text("加白", fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SystemTab(vm: GuardVm, backdrop: PrismalBackdrop) {
    val userWl = vm.userWhitelist()
    val origWl = vm.originalWhitelist()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            GlassCard(backdrop) {
                Column(Modifier.padding(12.dp)) {
                    Text("在线更新（GitHub Releases）", fontWeight = FontWeight.Bold)
                    Text("当前版本 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassActionButton(
                            text = if (vm.updateState is UpdateState.Checking) "检查中…" else "检查新版本",
                            backdrop = backdrop,
                            enabled = vm.updateState !is UpdateState.Checking &&
                                vm.updateState !is UpdateState.Downloading,
                            onClick = { vm.checkUpdate(true) }
                        )
                        when (val st = vm.updateState) {
                            is UpdateState.Available -> Text("发现 v${st.info.versionName}",
                                color = appPalette().amber, fontSize = 12.sp)
                            else -> Unit
                        }
                    }
                }
            }
        }
        item {
            GlassCard(backdrop) {
                Column(Modifier.padding(12.dp)) {
                    Text("免限制白名单（自定义保护）", fontWeight = FontWeight.Bold)
                    Text(
                        "加入后一键优化、批量限制与单应用限制都会跳过该应用；也可在「应用管控」中点「加白」。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = vm.safeInput,
                            onValueChange = { vm.safeInput = it },
                            label = { Text("输入包名，如 com.example.app") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            val p = vm.safeInput.trim()
                            if (ShellCommands.pkgSafe(p)) {
                                vm.toggleSafe(p)
                                vm.safeInput = ""
                            } else vm.msg = "请输入正确的包名"
                        }) { Text("加入") }
                    }
                    val suggestions = vm.thirdParty.filter {
                        vm.safeInput.isNotBlank() && (it.contains(vm.safeInput, true) ||
                            vm.label(it).contains(vm.safeInput, true)) && it !in vm.safePkgs && it !in Prefs.PROTECTED
                    }.take(4)
                    suggestions.forEach { p ->
                        TextButton(onClick = {
                            vm.toggleSafe(p)
                            vm.safeInput = ""
                        }) { Text("+ ${vm.label(p)} ($p)", fontSize = 10.sp) }
                    }
                    if (vm.safePkgs.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("已加入：", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        vm.safePkgs.sorted().forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text("${vm.label(p)} ($p)", fontSize = 11.sp, modifier = Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = { vm.toggleSafe(p) }) { Text("移除", fontSize = 11.sp) }
                            }
                        }
                    }
                }
            }
        }
        item {
            GlassCard(backdrop) {
                Column(Modifier.padding(12.dp)) {
                    Text("Doze 用户白名单", fontWeight = FontWeight.Bold)
                    Text(
                        "白名单中的应用不受深度休眠限制，是息屏耗电的常见来源。建议移出非必要应用（电话/短信/闹钟/VPN 等已受保护）。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = vm.dozeInput,
                            onValueChange = { vm.dozeInput = it },
                            label = { Text("手动添加包名到 Doze 白名单") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { vm.addDozeWhitelist(vm.dozeInput) }, enabled = vm.ready) {
                            Text("添加")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (userWl.isEmpty()) Text("当前用户白名单为空", fontSize = 12.sp)
                    userWl.sorted().forEach { pkg ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "${vm.label(pkg)}  (${pkg})",
                                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    vm.runSystem(
                                        "移出 Doze 白名单",
                                        "允许 ${vm.label(pkg)} 在息屏后进入休眠。",
                                        listOf(ShellCommands.dozeWhitelistRemove(pkg))
                                    )
                                },
                                enabled = vm.ready && !vm.isSafe(pkg)
                            ) { Text("移出", fontSize = 11.sp) }
                        }
                    }
                    val removable = origWl - userWl
                    if (removable.isNotEmpty()) {
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        Text("本应用曾移出（可恢复）", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        removable.sorted().forEach { pkg ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text("${vm.label(pkg)} ($pkg)", fontSize = 11.sp, modifier = Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = {
                                    vm.runSystem("恢复 Doze 白名单", "重新允许 ${vm.label(pkg)} 保持唤醒。",
                                        listOf(ShellCommands.dozeWhitelistAdd(pkg)))
                                }, enabled = vm.ready) { Text("恢复", fontSize = 11.sp) }
                            }
                        }
                    }
                }
            }
        }
        item {
            GlassCard(backdrop) {
                Column(Modifier.padding(12.dp)) {
                    Text("全局省电开关", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    RowButton("开启自适应省电", "按使用习惯自动限制不常用应用后台", vm.ready) {
                        vm.runSystem("开启自适应省电", "启用系统自适应省电策略。", listOf(ShellCommands.adaptivePowerSaver(true)))
                    }
                    RowButton("关闭自适应省电", "恢复默认后台策略", vm.ready) {
                        vm.runSystem("关闭自适应省电", "关闭系统自适应省电策略。", listOf(ShellCommands.adaptivePowerSaver(false)))
                    }
                    RowButton("开启低电量模式", "限制后台与性能以延长续航", vm.ready) {
                        vm.runSystem("开启低电量模式", "启用系统省电模式（不影响通话与短信）。", listOf(ShellCommands.powerMode(true)))
                    }
                    RowButton("关闭低电量模式", "退出省电模式", vm.ready) {
                        vm.runSystem("关闭低电量模式", "退出系统省电模式。", listOf(ShellCommands.powerMode(false)))
                    }
                    RowButton("立即强制深度休眠", "无视充电/屏幕状态直接切入 Doze deep（需息屏观察效果）", vm.ready) {
                        vm.runSystem("强制深度休眠", "强制进入深度 Doze，可能暂停后台网络与同步；使用「退出强制休眠」恢复。",
                            listOf(ShellCommands.dozeForceIdle(true)))
                    }
                    RowButton("退出强制休眠", "恢复正常 Doze 状态", vm.ready) {
                        vm.runSystem("退出强制休眠", "恢复系统正常 Doze 调度。", listOf(ShellCommands.dozeUnforce()))
                    }
                    RowButton("清理缓存进程", "执行 am kill-all，仅结束可安全回收的后台进程", vm.ready) {
                        vm.runSystem("清理缓存进程", "结束系统缓存中的后台进程，不影响前台应用。", listOf(ShellCommands.killAll()))
                    }
                }
            }
        }
        item {
            GlassCard(backdrop) {
                Column(Modifier.padding(12.dp)) {
                    Text("使用说明与风险提示", fontWeight = FontWeight.Bold)
                    Text(
                        "· 所有操作均通过 Shizuku(shell 2000) 调用系统命令，不需要 Root。\n" +
                            "· 「标准限制」= AppOps 禁止后台 + 后台限制等级 + 取消定时任务 + 移出 Doze 白名单 + 强制停止。\n" +
                            "· 「严格」额外禁止唤醒锁并放入受限桶，可能导致消息延迟，请仅对非即时通讯应用使用。\n" +
                            "· 电话、短信、闹钟、输入法、启动器、Shizuku 等核心包默认受保护，不会被一键优化触及。\n" +
                            "· 恢复默认会重置本应用设置的 AppOps 与后台限制；如需完整还原白名单请点「恢复」。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun RowButton(title: String, desc: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else Color.Gray)
            Text(desc, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("执行 ›", fontSize = 12.sp, color = appPalette().blue)
    }
    HorizontalDivider()
}

@Composable
fun LogsTab(vm: GuardVm, backdrop: PrismalBackdrop) {
    val pal = appPalette()
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { Prefs.clearLogs(vm.ctx); vm.logs = emptyList() }) { Text("清空日志") }
            OutlinedButton(onClick = {
                val text = vm.logs.joinToString("\n") { "[${it.time}] ${it.text}" }
                val cb = vm.ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("省电管家日志", text))
                vm.msg = "日志已复制到剪贴板"
            }) { Text("复制全部") }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(vm.logs, key = { i, l -> "${l.time}-${l.text}-$i" }) { _, l ->
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = if (isSystemInDarkTheme()) 0.16f else 0.36f),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text("${l.time}  ${if (l.ok) "成功" else "含失败"}", fontSize = 10.sp,
                            color = if (l.ok) pal.green else pal.red)
                        Text(l.text, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmDialog(c: ConfirmState, vm: GuardVm, backdrop: PrismalBackdrop) {
    AlertDialog(
        onDismissRequest = { vm.confirm = null },
        title = { Text(c.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(c.desc, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Text("命令预览（共 ${c.commands.size} 条）：", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                c.commands.take(10).forEach { Text("  ${it.joinToString(" ")}", fontSize = 10.sp) }
                if (c.commands.size > 10) Text("  … 其余 ${c.commands.size - 10} 条", fontSize = 10.sp)
            }
        },
        confirmButton = {
            GlassActionButton(text = "确认执行", backdrop = backdrop, onClick = { vm.executeConfirmed() })
        },
        dismissButton = { TextButton(onClick = { vm.confirm = null }) { Text("取消") } }
    )
}

@Composable
fun DetailDialog(vm: GuardVm, app: AppPower, backdrop: PrismalBackdrop) {
    val pal = appPalette()
    val pkg = app.packages.firstOrNull()
    AlertDialog(
        onDismissRequest = { vm.detail = null },
        title = { Text(pkg?.let { vm.label(it) } ?: "UID u0a${app.uid}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("包名：${app.packages.joinToString(", ")}\nUID：u0a${app.uid}", fontSize = 11.sp)
                Text(
                    "总耗电 %.1f mAh · 前台 %.1f · 后台 %.1f · 前台服务 %.1f · 唤醒锁 %.1f (%s)"
                        .format(app.totalMah, app.fgMah, app.bgMah, app.fgsMah, app.wakelockMah,
                            app.wakelockTime.ifBlank { "0" }),
                    fontSize = 11.sp, color = pal.amber
                )
                if (app.reasons.isNotEmpty()) {
                    Text("异常原因：${app.reasons.joinToString("；")}", fontSize = 11.sp, color = pal.red)
                }
                if (vm.detailStatus.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text("当前限制状态：", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    Text(vm.detailStatus, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                Text("系统明细（唤醒锁 / 任务 / 服务）：", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                vm.detailLines.forEach { Text("· ${it.take(160)}", fontSize = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
        confirmButton = { TextButton(onClick = { vm.detail = null }) { Text("关闭") } },
        dismissButton = {
            if (pkg != null && pkg !in Prefs.PROTECTED) {
                Row {
                    TextButton(onClick = { vm.detail = null; vm.applyProfile(listOf(pkg), Profile.STRICT) }) {
                        Text("严格", fontSize = 11.sp)
                    }
                    TextButton(onClick = { vm.detail = null; vm.restore(listOf(pkg)) }) { Text("恢复") }
                    Button(onClick = { vm.detail = null; vm.applyProfile(listOf(pkg), Profile.STANDARD) }) {
                        Text("标准限制")
                    }
                }
            }
        }
    )
}
