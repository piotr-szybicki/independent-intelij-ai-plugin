package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpServerConfig
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project

internal object McpAuthJsonWriter {
    fun addServer(
        project: Project,
        server: McpServerConfig,
    ) {
        val configurations = AgentConfigurations.getInstance(project)
        var resolvedFile: com.intellij.openapi.vfs.VirtualFile? = null
        WriteIntentReadAction.run { resolvedFile = configurations.virtualFile() }
        val file = resolvedFile ?: error("The auth JSON configuration file is unavailable.")

        WriteIntentReadAction.run {
            val document =
                FileDocumentManager.getInstance().getDocument(file)
                    ?: error("Cannot open the configuration file for editing.")
            val root = JsonParser.parseString(document.text).asJsonObject
            val existing = root.get("mcpServers")
            require(existing == null || existing.isJsonObject) { "mcpServers must be an object." }
            val servers = existing?.asJsonObject ?: JsonObject().also { root.add("mcpServers", it) }
            require(!servers.has(server.name)) { "A server with this name already exists." }
            servers.add(server.name, toJson(server))
            val updated =
                GsonBuilder()
                    .setPrettyPrinting()
                    .disableHtmlEscaping()
                    .create()
                    .toJson(root) + "\n"
            WriteCommandAction.runWriteCommandAction(project) { document.setText(updated) }
            FileDocumentManager.getInstance().saveDocument(document)
        }
    }

    private fun toJson(server: McpServerConfig): JsonObject =
        JsonObject().apply {
            if (server.isStdio) {
                addProperty("command", server.command)
                if (server.args.isNotEmpty()) {
                    add("args", JsonArray().apply { server.args.forEach { add(it) } })
                }
                if (server.env.isNotEmpty()) {
                    add(
                        "env",
                        JsonObject().apply {
                            server.env.forEach { (key, value) -> addProperty(key, value) }
                        },
                    )
                }
            } else {
                addProperty("url", server.url)
                if (server.headers.isNotEmpty()) {
                    add(
                        "headers",
                        JsonObject().apply {
                            server.headers.forEach { (key, value) -> addProperty(key, value) }
                        },
                    )
                }
            }
        }
}
