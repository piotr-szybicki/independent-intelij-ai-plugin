package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject

internal object ShellCommandSchema {
    fun build(maxTimeoutSeconds: Int): JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "command",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                "The command line to run, in the syntax of the shell configured for the IDE. " +
                                    "Pipes and redirection are allowed.",
                            )
                        },
                    )
                    add(
                        "working_dir",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                "Directory to run in: a project-relative path or an absolute path " +
                                    "inside the project. " +
                                    "Omit or use '.' for the project root.",
                            )
                        },
                    )
                    add(
                        "timeout_seconds",
                        JsonObject().apply {
                            addProperty("type", "integer")
                            addProperty(
                                "description",
                                "Optional. Return after this many seconds while leaving the process and its console " +
                                    "running. Omit to use the default timeout. Maximum $maxTimeoutSeconds.",
                            )
                        },
                    )
                    add(
                        "detect_idle",
                        JsonObject().apply {
                            addProperty("type", "boolean")
                            addProperty(
                                "description",
                                "Optional. Defaults to true. When true, returns early if the process has no CPU " +
                                    "activity and no new output for a short period (likely waiting for input). Set " +
                                    "to false for servers or watchers that are legitimately idle.",
                            )
                        },
                    )
                },
            )
            add("required", JsonArray().apply { add("command") })
        }
}
