package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Files
import java.nio.file.Path

@Service(Service.Level.PROJECT)
class AgentConfigurations(
    private val project: Project,
) {
    data class Loaded(
        val configurations: List<AgentConfiguration>,
        val error: String?,
    )

    data class LoadedDatabase(
        val database: UsageDatabaseConfig,
        val error: String?,
    )

    data class LoadedTempo(
        val tempo: TempoConfig,
        val error: String?,
    )

    data class LoadedFindInFiles(
        val findInFiles: FindInFilesConfig,
        val error: String?,
    )

    data class LoadedAgents(
        val roster: AgentRosterConfig,
        val error: String?,
    )

    data class LoadedSummarizer(
        val summarizer: SummarizerConfig,
        val error: String?,
    )

    data class LoadedConversationDefaults(
        val defaults: ConversationDefaultsConfig,
        val error: String?,
    )

    data class LoadedDecisionModel(
        val decisionModel: DecisionModelConfig,
        val error: String?,
    )

    val path: Path?
        get() = configuredPath()

    val isReadOnly: Boolean
        get() = true

    val unavailableReason: String?
        get() {
            val raw = System.getenv(AgentConfiguration.PATH_ENV_VAR)
            val setupInstructions = AgentConfiguration.SETUP_INSTRUCTIONS
            AgentConfiguration.environmentProblem(raw)?.let { return "$it $setupInstructions" }

            val configured = configuredPath() ?: return setupInstructions
            if (!Files.isRegularFile(configured) || !Files.isReadable(configured)) {
                return "\$${AgentConfiguration.PATH_ENV_VAR} names $configured, " +
                    "which is not a readable regular file. " +
                    setupInstructions
            }
            return configurationError()?.let { "$it $setupInstructions" }
        }

    fun createIfMissing(): Path? {
        val file = path ?: return null
        return file.takeIf { Files.isRegularFile(it) }
    }

    fun virtualFile(): VirtualFile? =
        createIfMissing()?.let { LocalFileSystem.getInstance().refreshAndFindFileByIoFile(it.toFile()) }

    fun text(): String? {
        val file = path?.takeIf { Files.exists(it) } ?: return null
        val onDisk = runCatching { Files.readString(file) }.getOrNull()
        val virtualFile = LocalFileSystem.getInstance().findFileByIoFile(file.toFile()) ?: return onDisk
        return ReadAction.computeBlocking<String?, RuntimeException> {
            FileDocumentManager.getInstance().getCachedDocument(virtualFile)?.text
        } ?: onDisk
    }

    fun load(): Loaded {
        val file = path ?: return Loaded(emptyList(), unavailableReason ?: "A configuration file is required.")
        if (!Files.exists(file)) return Loaded(emptyList(), notThere())
        return try {
            val configurations = AgentConfiguration.parseAll(text().orEmpty())
            if (configurations.isEmpty()) {
                Loaded(emptyList(), "${AgentConfiguration.FILE_NAME} has no configurations in it")
            } else {
                Loaded(WorkspaceConfigurationMerger.applyProviderPreferences(configurations, workspaceState()), null)
            }
        } catch (e: AgentConfigurationException) {
            Loaded(emptyList(), "${AgentConfiguration.FILE_NAME} is ${e.message}")
        } catch (e: Exception) {
            Loaded(emptyList(), "${AgentConfiguration.FILE_NAME} could not be read: ${e.message}")
        }
    }

    private fun notThere(): String =
        path?.let { "\$${AgentConfiguration.PATH_ENV_VAR} names $it, which is not there." }
            ?: (
                AgentConfiguration.environmentProblem(System.getenv(AgentConfiguration.PATH_ENV_VAR))
                    ?: AgentConfiguration.SETUP_INSTRUCTIONS
            )

    private fun configurationError(): String? =
        listOf(
            load().error,
            usageDatabase().error,
            tempo().error,
        ).firstOrNull { it != null }

    private fun workspaceState(): WorkspaceConfigurationState.State {
        val state = WorkspaceConfigurationState.getInstance(project).state
        if (!state.initializedFromAppDefaults) {
            val appState = runCatching { AICodingAgentSettingsState.getInstance().state }.getOrNull()
            WorkspaceConfigurationMerger.importAppDefaults(appState, state)
        }
        return state
    }

    fun decisionModel(): LoadedDecisionModel {
        val file = path ?: return LoadedDecisionModel(DecisionModelConfig.OFF, null)
        if (!Files.exists(file)) return LoadedDecisionModel(DecisionModelConfig.OFF, null)
        return try {
            LoadedDecisionModel(DecisionModelConfig.parse(text().orEmpty()), null)
        } catch (e: AgentConfigurationException) {
            LoadedDecisionModel(DecisionModelConfig.OFF, "${AgentConfiguration.FILE_NAME} is ${e.message}")
        } catch (e: Exception) {
            LoadedDecisionModel(
                DecisionModelConfig.OFF,
                "${AgentConfiguration.FILE_NAME} could not be read: ${e.message}",
            )
        }
    }

    fun usageDatabase(): LoadedDatabase {
        val state = workspaceState()
        val file = path ?: return LoadedDatabase(UsageDatabaseConfig("", state.usageDatabaseEnabled), null)
        if (!Files.exists(file)) return LoadedDatabase(UsageDatabaseConfig("", state.usageDatabaseEnabled), null)
        return try {
            val parsed = UsageDatabaseConfig.parse(text().orEmpty())
            LoadedDatabase(parsed.copy(enabled = state.usageDatabaseEnabled), null)
        } catch (e: AgentConfigurationException) {
            LoadedDatabase(UsageDatabaseConfig.OFF, "${AgentConfiguration.FILE_NAME} is ${e.message}")
        } catch (e: Exception) {
            LoadedDatabase(UsageDatabaseConfig.OFF, "${AgentConfiguration.FILE_NAME} could not be read: ${e.message}")
        }
    }

    fun tempo(): LoadedTempo {
        val state = workspaceState()
        val overrideUrl = state.tempoUrl.trim()
        val file = path
        if (file == null || !Files.exists(file)) {
            val url = overrideUrl.ifBlank { TempoConfig.DEFAULT_URL }
            return LoadedTempo(TempoConfig(url = url, enabled = state.tempoEnabled), null)
        }
        return try {
            val parsed = TempoConfig.parse(text().orEmpty())
            val effectiveUrl =
                when {
                    overrideUrl.isNotBlank() -> overrideUrl
                    parsed.url.isNotBlank() -> parsed.url
                    else -> TempoConfig.DEFAULT_URL
                }
            LoadedTempo(
                parsed.copy(
                    url = effectiveUrl,
                    enabled = state.tempoEnabled,
                ),
                null,
            )
        } catch (e: AgentConfigurationException) {
            LoadedTempo(TempoConfig.OFF, "${AgentConfiguration.FILE_NAME} is ${e.message}")
        } catch (e: Exception) {
            LoadedTempo(TempoConfig.OFF, "${AgentConfiguration.FILE_NAME} could not be read: ${e.message}")
        }
    }

    fun findInFiles(): LoadedFindInFiles =
        LoadedFindInFiles(WorkspaceConfigurationMerger.toSections(workspaceState()).findInFiles, null)

    fun agents(): LoadedAgents = LoadedAgents(WorkspaceConfigurationMerger.toSections(workspaceState()).agents, null)

    fun summarizer(): LoadedSummarizer =
        LoadedSummarizer(WorkspaceConfigurationMerger.toSections(workspaceState()).summarizer, null)

    fun conversationDefaults(): LoadedConversationDefaults =
        LoadedConversationDefaults(WorkspaceConfigurationMerger.toSections(workspaceState()).conversationDefaults, null)

    fun resolve(
        configurationName: String,
        modelName: String,
    ): AgentConfiguration {
        val loaded = load()
        val configuration =
            select(loaded.configurations, configurationName)
                ?: error(loaded.error ?: "No configuration is available.")
        return configuration.withModel(modelName)
    }

    private fun configuredPath(): Path? {
        val raw = System.getenv(AgentConfiguration.PATH_ENV_VAR)
        val resolved = AgentConfiguration.configuredPath(raw)
        if (resolved == null && !raw.isNullOrBlank() && warnedAbout != raw) {
            warnedAbout = raw
            LOG.warn("\$${AgentConfiguration.PATH_ENV_VAR} is not a usable path: ${raw.trim()}")
        }
        return resolved
    }

    @Volatile
    private var warnedAbout: String? = null

    companion object {
        private val LOG = Logger.getInstance(AgentConfigurations::class.java)

        fun getInstance(project: Project): AgentConfigurations = project.getService(AgentConfigurations::class.java)

        fun select(
            configurations: List<AgentConfiguration>,
            wanted: String,
        ): AgentConfiguration? = configurations.firstOrNull { it.name == wanted } ?: configurations.firstOrNull()
    }
}
