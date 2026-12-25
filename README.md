# 联想省电管家（BgPowerGuard）

一款基于 **Shizuku**（免 Root）的 Android 后台耗电诊断与限制工具。

## 功能

- **耗电诊断**：读取 `dumpsys batterystats`，按 UID 关联应用名，展示耗电排行、唤醒锁 / 后台 CPU / 前台服务耗时及系统唤醒原因。为避免 Binder 1MB 限制，统计在 Shizuku shell 进程内流式过滤后回传。
- **应用管控**：支持搜索、批量选择，提供三档策略：
  - 温和：禁止后台运行（AppOps）+ 后台限制等级
  - 标准：温和 + 取消定时任务 + 移出 Doze 白名单 + 强制停止
  - 严格：标准 + 禁止唤醒锁 + 受限桶 + 立即 idle
- **系统策略**：Doze 用户白名单逐项移出/恢复、自适应省电、低电量模式、强制深度休眠、清理缓存进程。
- **一键优化**：自动识别持续后台耗电应用并应用标准策略，自动排除核心保护名单。
- **手动白名单**：
  - 免限制白名单（自定义保护）：可在「应用管控」点「加白」或在「系统策略」输入包名添加，加入后一键优化 / 批量限制 / 单应用限制均跳过。
  - Doze 白名单手动添加：在「系统策略」输入包名，调用 `cmd deviceidle whitelist +<pkg>` 允许应用在息屏休眠时保持运行。
- **在线更新**：对接 GitHub Releases 检查新版本并下载安装 APK；直连失败自动切换国内镜像（gh-proxy.com / gh-proxy.org / ghproxy.net），超时 30 秒并重试。
- **UI**：使用 PrismalAGSL（第三方 AGSL 液态玻璃插件）实现折射玻璃卡片、按钮与半透明胶囊标签，浅色 / 深色随系统自动切换。
- **操作日志**：记录每条系统命令的执行结果。

## 保护名单

电话、短信、闹钟、输入法、启动器、Shizuku、即时通讯（微信 / QQ / Telegram / WhatsApp）、支付、VPN 代理，以及 **eSIM / eUICC / 漫游 / 虚拟 SIM 模块**，避免一键优化造成消息延迟或号码无法激活。

## 后台行为

本应用**不驻留后台**：无常驻 Service、前台服务、定时任务或锁屏广播；Shizuku 用户服务为非 daemon，仅在 App 连接期间短暂存活。锁屏后系统可随时回收进程，**但已设置的系统级限制（AppOps、后台限制等级、Doze 白名单）持久生效**，关闭或卸载本应用也不会失效。回到前台会自动刷新状态。

## 使用

1. 安装 [Shizuku](https://github.com/RikkaApps/Shizuku) 并通过无线调试或电脑 adb 启动。
2. 打开本应用，点击「请求 Shizuku 授权」。
3. 在「耗电诊断」查看排行，点「一键优化后台耗电」或在「应用管控」单独设置。
4. 需要撤销时在「应用管控」点「恢复」。

## 构建

```bash
./gradlew assembleDebug assembleRelease
```

- `compileSdk 36` / `minSdk 31`，Kotlin 2.2.21 + AGP 8.13.0 + Compose Material3。
- 依赖 `dev.rikka.shizuku:api:13.1.5` 与 `provider:13.1.5`。

## 更新日志

### v2.3
- 检查更新改走 releases.atom（不限流），根治 api.github.com 未认证限流 403；atom 失败自动回退 API

### v2.2
- 在线更新网络优化：检查更新直连 api.github.com 失败/超时自动 fallback 国内镜像（gh-proxy.com、gh-proxy.org），超时 10 秒延长到 30 秒，全部失败后重试一次
- APK 下载同样支持镜像 fallback（gh-proxy.com、gh-proxy.org、ghproxy.net），下载不完整自动切下一个源
- 新增 GitHub Actions 云构建，推送后自动出 APK artifact
