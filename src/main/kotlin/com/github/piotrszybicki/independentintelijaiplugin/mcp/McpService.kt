package com.github.piotrszybicki.independentintelijaiplugin.mcp

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationMerger
import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationState
import com.github.piotrszybicki.independentintelijaiplugin.tools.ChatWorkingDirectory
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.io.File

@Service(Service.Level.PROJECT)
class McpService(
    private val project: Project,
) : Disposable,
    McpCatalog {
    data class ServerStatus(
        val name: String,
        val target: String,
        val toolCount: Int,
        val error: String?,
    )

    private val approvals = McpApprovalGate(project)

    private class Connection(
        val client: McpClient?,
        val tools: List<AICodingAgentTool>,
        val status: ServerStatus,
        val configuredTools: List<String>? = null,
    )

    private var connections: List<Connection>? = null
    private var builtFrom: String? = null
    private var builtRoot: String? = null
    private val selection = McpToolSelection()

    @Synchronized
    override fun tools(): List<AICodingAgentTool> {
        val all = current().flatMap { it.tools }
        val enabledSet = selection.enabled(emptySet())
        return all.filter { it.name in enabledSet }
    }

    @Synchronized
    fun selectTools(names: Collection<String>) {
        selection.set(names)
    }

    @Synchronized
    fun enabledTools(defaultNames: Collection<String>): List<AICodingAgentTool> {
        val enabled = selection.enabled(defaultNames)
        return current().flatMap { it.tools }.filter { it.name in enabled }
    }

    @Synchronized
    fun configuredDefaultTools(): List<String> =
        current().flatMap { connection ->
            val configured = connection.configuredTools ?: return@flatMap emptyList()
            connection.tools
                .filterIsInstance<McpTool>()
                .filter { it.toolName in configured }
                .map { it.name }
        }

    /** Every tool every connected server offers, before the settings page's selection narrows it. */
    @Synchronized
    override fun allTools(): List<AICodingAgentTool> = current().flatMap { it.tools }

    @Synchronized
    override fun statuses(): List<ServerStatus> = current().map { it.status }

    @Synchronized
    override fun reload() {
        connections?.forEach { runCatching { it.client?.close() } }
        connections = null
        builtFrom = null
    }

    fun bindApprovalBroker(broker: ApprovalBroker?) = approvals.bindBroker(broker)

    @Synchronized
    override fun dispose() = reload()

    private fun current(): List<Connection> {
        val text = AgentConfigurations.getInstance(project).text().orEmpty()
        // Trigger one-time legacy import if not yet done.
        AgentConfigurations.getInstance(project).conversationDefaults()
        val workspaceState = WorkspaceConfigurationState.getInstance(project).state
        val fingerprint = "$text|${workspaceState.mcpServerPreferences}"
        connections?.let { if (builtFrom == fingerprint && builtRoot == ChatWorkingDirectory.path(project)) return it }

        connections?.forEach { runCatching { it.client?.close() } }

        val built = connect(text, workspaceState)
        connections = built
        builtFrom = fingerprint
        builtRoot = ChatWorkingDirectory.path(project)
        return built
    }

    private fun connect(
        text: String,
        workspaceState: WorkspaceConfigurationState.State,
    ): List<Connection> {
        val configs =
            try {
                WorkspaceConfigurationMerger.applyMcpPreferences(
                    McpServerConfig.parseSettings(text),
                    workspaceState,
                )
            } catch (e: McpConfigException) {
                LOG.info("MCP configuration is unusable: ${e.message}")
                return listOf(
                    Connection(null, emptyList(), ServerStatus("(configuration)", "", 0, e.message)),
                )
            }

        val workingDir = ChatWorkingDirectory.path(project)?.let(::File)
        val usedNames = mutableSetOf<String>()

        return configs.filter { it.enabled }.map { config ->
            val client = McpClient(config, workingDir)
            try {
                val tools =
                    client.connect().filter { config.tools == null || it.name in config.tools }.map { descriptor ->
                        McpTool(
                            config,
                            client,
                            descriptor,
                            approvals,
                            uniqueName(usedNames, config, descriptor),
                        )
                    }
                LOG.info("MCP server '${config.name}' (${client.serverInfo}) offers ${tools.size} tools")
                Connection(client, tools, ServerStatus(config.name, config.target, tools.size, null), config.tools)
            } catch (e: Exception) {
                LOG.info("MCP server '${config.name}' did not connect: ${e.message}")
                runCatching { client.close() }
                Connection(null, emptyList(), ServerStatus(config.name, config.target, 0, e.message ?: e.toString()))
            }
        }
    }

    private fun uniqueName(
        used: MutableSet<String>,
        config: McpServerConfig,
        tool: McpToolDescriptor,
    ): String {
        val base = McpTool.qualifiedName(config.name, tool.name)
        var name = base
        var suffix = 2
        while (!used.add(name)) {
            name = base.take(124) + "_" + suffix++
        }
        return name
    }

    companion object {
        private val LOG = Logger.getInstance(McpService::class.java)

        fun getInstance(project: Project): McpService = project.getService(McpService::class.java)

        data class ProbeToolsResult(
            val serverName: String,
            val tools: List<McpToolDescriptor>,
            val error: String?,
        )

        fun probeTools(
            project: Project?,
            configs: List<McpServerConfig>,
        ): List<ProbeToolsResult> {
            val workingDir = project?.basePath?.let(::File)
            return configs.filter { it.enabled }.map { config ->
                val client = McpClient(config, workingDir)
                try {
                    val tools = client.connect()
                    ProbeToolsResult(config.name, tools, null)
                } catch (e: Exception) {
                    ProbeToolsResult(config.name, emptyList(), e.message ?: e.toString())
                } finally {
                    runCatching { client.close() }
                }
            }
        }

        fun probe(
            project: Project?,
            configs: List<McpServerConfig>,
        ): List<ServerStatus> {
            val workingDir = project?.basePath?.let(::File)
            return configs.map { config ->
                if (!config.enabled) return@map ServerStatus(config.name, config.target, 0, "disabled")
                val client = McpClient(config, workingDir)
                try {
                    val tools = client.connect()
                    ServerStatus(config.name, config.target, tools.size, null)
                } catch (e: Exception) {
                    ServerStatus(config.name, config.target, 0, e.message ?: e.toString())
                } finally {
                    runCatching { client.close() }
                }
            }
        }
    }
}
