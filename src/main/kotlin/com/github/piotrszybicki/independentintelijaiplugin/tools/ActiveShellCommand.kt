package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.execution.process.KillableColoredProcessHandler
import java.io.File
import java.util.concurrent.CountDownLatch

internal class ActiveShellCommand(
    val command: String,
    val workDir: File,
    val pid: Long,
    val consoleTitle: String,
    val output: CommandOutputFile,
    val handler: KillableColoredProcessHandler,
    val finished: CountDownLatch,
)
