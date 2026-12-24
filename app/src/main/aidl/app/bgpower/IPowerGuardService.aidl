package app.bgpower;

interface IPowerGuardService {
    /** 执行白名单内的系统命令，返回 "<exitCode>\n<stdout>" */
    String exec(in String[] argv);

    /** 在 shell 进程内过滤 dumpsys batterystats，仅返回精简的诊断文本（避免 Binder 1MB 限制） */
    String diagnostics();

    /** 在 shell 进程内提取指定 UID 的唤醒锁/服务/任务明细 */
    String uidReport(int uid);

    /** 返回本服务进程的 uid（Shizuku 用户服务应运行在 shell uid 2000） */
    int uid();
}
