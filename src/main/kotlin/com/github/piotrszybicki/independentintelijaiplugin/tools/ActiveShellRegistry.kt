package com.github.piotrszybicki.independentintelijaiplugin.tools

import java.util.concurrent.ConcurrentHashMap

internal object ActiveShellRegistry {
    private val byPid = ConcurrentHashMap<Long, ActiveShellCommand>()

    fun register(command: ActiveShellCommand) {
        byPid[command.pid] = command
    }

    fun unregister(command: ActiveShellCommand) {
        byPid.remove(command.pid, command)
    }

    fun findByPid(pid: Long): ActiveShellCommand? = byPid[pid]
}
