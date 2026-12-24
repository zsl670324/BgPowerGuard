package app.bgpower

import android.os.Process
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 运行在 Shizuku 用户服务进程（shell uid 2000）中。
 * - exec(): 执行白名单系统命令
 * - diagnostics()/uidReport(): 在 shell 进程内流式过滤 17MB 的 dumpsys batterystats，
 *   只把精简结果经 Binder 传回 App，避免 TransactionTooLargeException。
 */
class PowerGuardService : IPowerGuardService.Stub() {

    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "powerguard-exec").apply { isDaemon = true }
    }

    override fun uid(): Int = Process.myUid()

    override fun exec(argv: Array<String>): String {
        fun pack(code: Int, text: String) =
            "$code\n" + if (text.length > 900_000) text.take(900_000) + "\n(输出已截断)" else text.trim()

        if (!ShellCommands.isAllowed(argv)) {
            return pack(-2, "命令不在白名单中: ${argv.joinToString(" ")}")
        }
        return try {
            val p = ProcessBuilder(*argv).redirectErrorStream(true).start()
            val future = executor.submit<String> {
                p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            val text = try {
                future.get(15, TimeUnit.SECONDS)
            } catch (e: TimeoutException) {
                p.destroyForcibly()
                "命令执行超时(15s)"
            } catch (e: Exception) {
                p.destroyForcibly()
                "读取输出失败: ${e.message}"
            }
            val code = try {
                p.waitFor(2, TimeUnit.SECONDS)
                p.exitValue()
            } catch (e: IllegalThreadStateException) {
                p.destroyForcibly()
                -1
            }
            pack(code, text)
        } catch (e: IOException) {
            pack(-1, "执行失败: ${e.message}")
        } catch (t: Throwable) {
            pack(-1, "执行异常: ${t.message}")
        }
    }

    override fun diagnostics(): String {
        val globalPrefixes = listOf(
            "Estimated battery capacity:", "Computed drain:", "Discharge:",
            "Screen off discharge:", "Screen on discharge:", "Device deep doze discharge:",
            "Time on battery:", "Time on battery screen off:", "Time on battery screen doze:",
            "Total full wakelock time:", "Total partial wakelock time:",
            "WiFi Scan time:", "Connectivity changes:", "Estimated screen on time:",
            "Estimated screen off time:"
        )
        val sb = StringBuilder()
        var inPowerSection = false
        var wakeupCount = 0

        return try {
            val p = ProcessBuilder("dumpsys", "batterystats").redirectErrorStream(true).start()
            p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (line.trimStart().startsWith("Estimated power use (mAh)")) {
                        inPowerSection = true
                        sb.appendLine("Estimated power use (mAh):")
                    } else if (inPowerSection) {
                        if (line.startsWith("  All kernel wake locks:")) inPowerSection = false
                        else sb.appendLine(line)
                    } else if (globalPrefixes.any { line.trimStart().startsWith(it) }) {
                        sb.appendLine(line.trimStart())
                    } else if (line.startsWith("  Wakeup reason ") && wakeupCount < 8) {
                        wakeupCount++
                        sb.appendLine(line)
                    }
                }
            }
            p.waitFor(20, TimeUnit.SECONDS)
            sb.toString()
        } catch (t: Throwable) {
            "诊断失败: ${t.message}"
        }
    }

    override fun uidReport(uid: Int): String {
        val header = Regex("""^  u0a$uid:""")
        val nextHeader = Regex("""^  u\d+a\d+:""")
        val sb = StringBuilder()
        var inSection = false
        return try {
            val p = ProcessBuilder("dumpsys", "batterystats").redirectErrorStream(true).start()
            p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach scan@{ line ->
                    if (!inSection) {
                        if (header.matches(line)) { inSection = true; sb.appendLine(line.trim()) }
                    } else if (nextHeader.matches(line)) {
                        return@scan
                    } else if (
                        line.contains("Wake lock") || line.contains("Job ") ||
                        line.contains("Service ") || line.contains("Sensor ") ||
                        line.contains("Wakeup alarm") || line.contains("Fg Service for") ||
                        line.contains("Background for") || line.contains("Foreground for") ||
                        line.contains("Foreground activities") || line.contains("Top for") ||
                        line.contains("TOTAL wake") || line.contains("Wifi Scan")
                    ) {
                        sb.appendLine(line.trim())
                        if (sb.length > 30_000) return@scan
                    }
                }
            }
            p.waitFor(20, TimeUnit.SECONDS)
            sb.toString()
        } catch (t: Throwable) {
            "明细读取失败: ${t.message}"
        }
    }
}
