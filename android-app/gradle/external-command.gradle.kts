/**
 * 共享外部命令执行辅助。
 *
 * 这里只做一件事：
 * - 执行显式命令
 * - 继承 stdout/stderr
 * - 非零退出码立即失败
 */
extra["runExternalCommand"] = { command: List<String> ->
    val process = ProcessBuilder(command)
        .redirectOutput(ProcessBuilder.Redirect.INHERIT)
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start()
    val exitCode = process.waitFor()
    check(exitCode == 0) {
        "命令执行失败（exit=$exitCode）：${command.joinToString(" ")}"
    }
}
