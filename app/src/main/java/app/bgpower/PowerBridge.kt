package app.bgpower

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

enum class ShizukuState { NOT_RUNNING, NEED_PERMISSION, READY }

data class CmdResult(val code: Int, val out: String) {
    val ok: Boolean get() = code == 0
}

/** 连接 Shizuku 用户服务并串行执行所有调用（保证命令顺序，避免并发写系统状态） */
object PowerBridge {
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "powerguard-cmds").apply { isDaemon = true }
    }
    private val lock = Any()
    private val tasks = ArrayDeque<() -> Unit>()
    private val stateListeners = CopyOnWriteArrayList<(ShizukuState) -> Unit>()
    private var svc: IPowerGuardService? = null
    @Volatile private var binding = false
    private var listenersRegistered = false

    @Volatile
    private var serviceUid = -1

    private val args by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, PowerGuardService::class.java.name)
        ).processNameSuffix("powerguard").daemon(false).version(BuildConfig.VERSION_CODE)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            synchronized(lock) {
                svc = if (binder != null) IPowerGuardService.Stub.asInterface(binder) else null
                binding = false
            }
            serviceUid = try { svc?.uid() ?: -1 } catch (_: Throwable) { -1 }
            notifyState()
            drain()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(lock) { svc = null; binding = false }
            serviceUid = -1
            notifyState()
        }
    }

    fun init(ctx: Context) {
        if (listenersRegistered) return
        listenersRegistered = true
        try {
            Shizuku.addBinderReceivedListener { notifyState() }
            Shizuku.addBinderDeadListener {
                synchronized(lock) { svc = null; binding = false }
                serviceUid = -1
                notifyState()
            }
        } catch (_: Throwable) {
        }
    }

    fun state(): ShizukuState {
        val alive = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        if (!alive) return ShizukuState.NOT_RUNNING
        return try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED)
                ShizukuState.READY else ShizukuState.NEED_PERMISSION
        } catch (_: Throwable) {
            ShizukuState.NEED_PERMISSION
        }
    }

    fun uid(): Int = serviceUid

    fun addStateListener(l: (ShizukuState) -> Unit) {
        stateListeners.add(l)
        l(state())
    }

    fun removeStateListener(l: (ShizukuState) -> Unit) { stateListeners.remove(l) }

    private fun notifyState() {
        val s = state()
        stateListeners.forEach { l -> runCatching { main.post { l(s) } } }
    }

    fun requestPermission() {
        if (try { Shizuku.pingBinder() } catch (_: Throwable) { false }) {
            Shizuku.requestPermission(0)
        }
    }

    private fun enqueue(task: () -> Unit) {
        synchronized(lock) { tasks.addLast(task) }
        ensureBound()
        drain()
    }

    private fun current(): IPowerGuardService? = synchronized(lock) { svc }?.takeIf {
        runCatching { it.asBinder().isBinderAlive }.getOrDefault(false)
    }

    private fun dropService() {
        synchronized(lock) { svc = null; binding = false }
        serviceUid = -1
        main.post { notifyState() }
    }

    fun exec(argv: Array<String>, callback: (CmdResult) -> Unit) {
        if (!ShellCommands.isAllowed(argv)) {
            callback(CmdResult(-2, "命令不在白名单中: ${argv.joinToString(" ")}"))
            return
        }
        enqueue {
            val s = current()
            val res = if (s == null) {
                CmdResult(-3, "Shizuku 服务未连接")
            } else {
                val raw = try {
                    s.exec(argv) ?: "-1\n调用返回为空"
                } catch (t: Throwable) {
                    dropService()
                    "-1\n调用失败: ${t.message}"
                }
                val pos = raw.indexOf('\n')
                val code = (if (pos > 0) raw.substring(0, pos) else raw).trim().toIntOrNull() ?: -1
                val text = if (pos >= 0) raw.substring(pos + 1) else ""
                CmdResult(code, text)
            }
            main.post { callback(res) }
        }
    }

    fun diagnostics(callback: (String) -> Unit) {
        enqueue {
            val s = current()
            val text = if (s == null) "" else try {
                s.diagnostics() ?: ""
            } catch (t: Throwable) {
                dropService()
                "诊断失败: ${t.message}"
            }
            main.post { callback(text) }
        }
    }

    fun uidReport(uid: Int, callback: (String) -> Unit) {
        enqueue {
            val s = current()
            val text = if (s == null) "" else try {
                s.uidReport(uid) ?: ""
            } catch (t: Throwable) {
                dropService()
                "明细读取失败: ${t.message}"
            }
            main.post { callback(text) }
        }
    }

    /** 顺序执行多条命令，全部完成后回调（结果与 commands 一一对应） */
    fun execBatch(commands: List<Array<String>>, callback: (List<CmdResult>) -> Unit) {
        val results = ArrayList<CmdResult>(commands.size)
        fun next(i: Int) {
            if (i >= commands.size) {
                callback(results)
                return
            }
            exec(commands[i]) { r ->
                results.add(r)
                next(i + 1)
            }
        }
        next(0)
    }

    private fun ensureBound() {
        if (state() != ShizukuState.READY) return
        val need = synchronized(lock) {
            if (current() != null || binding) false
            else { binding = true; true }
        }
        if (need) {
            val r = Runnable {
                try {
                    Shizuku.bindUserService(args, conn)
                } catch (t: Throwable) {
                    synchronized(lock) { binding = false }
                    notifyState()
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) r.run() else main.post(r)
        }
    }

    private fun drain() {
        executor.execute {
            while (true) {
                // 用户服务由 Shizuku 异步拉起（首次可能需 1~3 秒），等待绑定完成后再执行命令
                if (current() == null && binding) {
                    val deadline = System.currentTimeMillis() + 10_000
                    while (current() == null && binding && System.currentTimeMillis() < deadline) {
                        Thread.sleep(80)
                    }
                }
                val task = synchronized(lock) { tasks.removeFirstOrNull() } ?: break
                runCatching { task() }
            }
        }
    }
}
