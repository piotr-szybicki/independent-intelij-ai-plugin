package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentFiles
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgent
import com.github.piotrszybicki.independentintelijaiplugin.changes.ChangeSessionService
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatTitleSummarizer
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredChat
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpService
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import com.github.piotrszybicki.independentintelijaiplugin.settings.ProjectSystemPrompt
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillCatalog
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillDefinition
import com.github.piotrszybicki.independentintelijaiplugin.tools.AskTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.AttachLibrarySourcesTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.RunActionTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.RunShellCommandTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.SendShellInputTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.SummarizeTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.SystemOneHangClassifier
import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCatalog
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel

internal class ChatPanel(
    private val project: Project,
) : Disposable {
    private val chatHistory by lazy { ChatHistoryService.getInstance(project) }
    private val changeSession = ChangeSessionService.getInstance(project)
    private val mcp by lazy { McpService.getInstance(project) }
    private val builtInTools = ToolCatalog.buildAll(project)
    private val shellTool = builtInTools.filterIsInstance<RunShellCommandTool>().firstOrNull()
    private val sendShellInputTool = builtInTools.filterIsInstance<SendShellInputTool>().firstOrNull()
    private val runActionTool = builtInTools.filterIsInstance<RunActionTool>().firstOrNull()
    private val attachLibrarySourcesTool = builtInTools.filterIsInstance<AttachLibrarySourcesTool>().firstOrNull()
    private val summarizeTool = builtInTools.filterIsInstance<SummarizeTool>().firstOrNull()
    private val titleSummarizer by lazy { ChatTitleSummarizer(project, summarizeTool ?: SummarizeTool(project)) }
    private val persistence =
        ChatPersistenceCoordinator(
            project = project,
            chatHistory = { chatHistory },
            titleSummarizer = { titleSummarizer },
            onTitleSummarized = ::onTitleSummarized,
        )
    private val askTool = builtInTools.filterIsInstance<AskTool>().firstOrNull()

    private val toolResolver =
        ConversationToolResolver(
            project = project,
            builtInTools = builtInTools,
            mcp = mcp,
            changeSession = changeSession,
            prepareHandoff = { definition, task -> handoffCoordinator.prepareToolHandoff(definition, task) },
        )

    private var session = ConversationSession.fresh(toolResolver.defaultConversationTools())

    private val toolsButton =
        ConversationToolsButton(
            project = project,
            mcpTools = { mcp.allTools() },
            canDelegate = { session.activeAgent == null },
            inherited = { toolResolver.inheritedTools(session.activeAgent) },
            onChanged = ::conversationToolsChosen,
        ).also { it.component.name = "chat.conversationToolsButton" }

    private val composer =
        ChatComposerPanel(
            project = project,
            changeSession = changeSession,
            currentChatId = { session.id },
            currentPromptHistory = { session.promptHistory },
            activeSkills = { session.conversationTools.activeSkills },
            onSend = ::send,
            onSessionOption = ::applySessionOption,
            onSkillAdded = ::addSkill,
            onSkillRemoved = { skill -> session.clearInvokedSkills(skill.name) },
            onOpenAgentFile = ::openAgentFile,
        )

    private val providerBar =
        ProviderBar(
            project = project,
            onStatus = { composer.footer.statusText = it },
            trailing = toolsButton.component,
        ).also { it.component.name = "chat.providerBar" }

    private val agentBanner =
        AgentBanner(
            onOpenParent = ::openChat,
            onOpenSpec = { openAgentFile() },
        ).also { it.component.name = "chat.agentBanner" }

    private val ledger: TranscriptLedger =
        TranscriptLedger(
            project = project,
            onCancelTurn = { turnCoordinator.cancelTurn() },
            onSideChat = { sideChatCoordinator.startTextSideChat(it) },
            onRestoreCheckpoint = ::restoreCheckpoint,
            handoffCallbacks = { handoffCoordinator },
        )

    private val agent =
        AICodingAgent(
            tools = { toolResolver.resolveActiveTools(session.conversationTools, session.activeAgent) },
            prompt = { ProjectSystemPrompt.read(project) },
            skills = { SkillCatalog.describe(project, session.conversationTools.activeSkills) },
        )

    private val turnCoordinator: TurnCoordinator =
        TurnCoordinator(
            project = project,
            agent = agent,
            ledger = ledger,
            askTool = askTool,
            summarizeTool = summarizeTool,
            resolveTools = { toolResolver.resolveActiveTools(session.conversationTools, session.activeAgent) },
            currentSession = { session },
            providerBar = providerBar,
            onPendingApprovalsChanged = { count, latestTitle ->
                ChatWindowService.getInstance(project).approvalIndicator.update(component, count, latestTitle)
            },
            callbacks =
                ChatPanelHostFactory.turnCallbacks(
                    composer = composer,
                    ledger = ledger,
                    currentSession = { session },
                    saveCurrentChat = { active -> saveCurrentChat(active = active) },
                ),
        )

    private val handoffCoordinator: AgentHandoffCoordinator =
        AgentHandoffCoordinator(
            project = project,
            chatHistory = { chatHistory },
            ledger = ledger,
            setStatus = { composer.footer.statusText = it },
            isBusy = { turnCoordinator.isBusy },
            currentSession = { session },
            host =
                ChatPanelHostFactory.handoffHost(
                    saveCurrentChat = ::saveCurrentChat,
                    openChat = ::openChat,
                    startAgentChat = ::startAgentChat,
                ),
        )

    private val sideChatCoordinator =
        SideChatCoordinator(
            isBusy = { turnCoordinator.isBusy },
            currentSession = { session },
            isTranscriptEmpty = { ledger.isEmpty },
            providerBar = providerBar,
            composer = composer,
            host =
                ChatPanelHostFactory.sideChatHost(
                    saveCurrentChat = ::saveCurrentChat,
                    switchToFreshSession = { parentChatId, toolsOverride, providerSelection ->
                        switchToFreshSession(
                            parentChatId = parentChatId,
                            toolsOverride = toolsOverride,
                            providerSelection = providerSelection,
                        )
                    },
                ),
        )

    private val turnSubmitter: ChatTurnSubmitter =
        ChatTurnSubmitter(
            project = project,
            currentSession = { session },
            turnCoordinator = turnCoordinator,
            handoffCoordinator = handoffCoordinator,
            composer = composer,
            ledger = ledger,
            applySessionOption = ::applySessionOption,
            onRefreshContext = { refreshContextDisplay() },
            onClearEmptyChat = { id ->
                persistence.clearAutoTitleAttempt(id)
                chatHistory.delete(id)
            },
            onSaveChat = { saveCurrentChat(active = true) },
        )

    private val sessionOps: ChatPanelSessionOps =
        ChatPanelSessionOps(
            project = project,
            chatHistory = { chatHistory },
            toolResolver = toolResolver,
            turnCoordinator = turnCoordinator,
            providerBar = providerBar,
            ledger = ledger,
            composer = composer,
            callbacks =
                ChatPanelSessionOps.Callbacks(
                    currentSession = { session },
                    setSession = { session = it },
                    snapshotCurrentSession = ::snapshotCurrentSession,
                    syncSessionChrome = ::syncSessionChrome,
                    refreshContextDisplay = ::refreshContextDisplay,
                ),
        )

    private val changeSessionListener = ChangeSessionService.Listener { count -> composer.updateChangedFiles(count) }

    private val header: JPanel =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            add(providerBar.component, BorderLayout.NORTH)
            add(agentBanner.component, BorderLayout.SOUTH)
        }

    val component: JComponent =
        JPanel(BorderLayout()).apply {
            name = "chat.root"
            isOpaque = true
            background = ChatColors.background
            add(header, BorderLayout.NORTH)
            add(ledger.component, BorderLayout.CENTER)
            add(composer.component, BorderLayout.SOUTH)
        }

    val currentChatId: String
        get() = session.id

    val canDeleteCurrentChat: Boolean
        get() = !turnCoordinator.isBusy

    val currentConfigurationName: String
        get() = providerBar.configurationName

    fun onTitleSummarized(
        chatId: String,
        title: String,
    ) {
        if (session.id == chatId) {
            session.summarizedTitle = title
        }
    }

    init {
        shellTool?.bindApprovalBroker(turnCoordinator.approvalBroker)
        val decisionModelConfig = AgentConfigurations.getInstance(project).decisionModel().decisionModel
        shellTool?.bindHangClassifier(
            if (decisionModelConfig.isConfigured) {
                SystemOneHangClassifier(
                    endpoint = decisionModelConfig.url,
                    apiKey = decisionModelConfig.resolvedToken(),
                    model = decisionModelConfig.model,
                )
            } else {
                null
            },
        )
        sendShellInputTool?.bindApprovalBroker(turnCoordinator.approvalBroker)
        shellTool?.bindStreamListener(
            ShellStreamBridge(
                project = project,
                currentChatId = { session.id },
                activeRunningTool = { ledger.activeRunningTool },
                onDecision = { decision, confidence, details ->
                    ledger.addClassifierDecision(decision, confidence, details)
                },
            ),
        )
        runActionTool?.bindApprovalBroker(turnCoordinator.approvalBroker)
        attachLibrarySourcesTool?.bindApprovalBroker(turnCoordinator.approvalBroker)
        mcp.bindApprovalBroker(turnCoordinator.approvalBroker)
        changeSession.addListener(changeSessionListener)
        providerBar.seedFromDefault()
        syncSessionChrome()
    }

    fun refreshProviderBar() = providerBar.refresh()

    override fun dispose() {
        turnCoordinator.resetTransientState(cancelActive = true)
        changeSession.removeListener(changeSessionListener)
        saveCurrentChat(active = true, background = false)
    }

    fun restoreLastChatNow() = sessionOps.restoreLastChatNow()

    fun startNewChat() {
        if (turnCoordinator.isBusy) return
        saveCurrentChat(active = false)
        switchToFreshSession()
        composer.footer.clearStatus()
        composer.draftText = ""
    }

    fun startSideChat(
        code: String,
        displayPath: String,
        filePath: String?,
        extension: String,
        lineRange: String,
        subChat: Boolean,
    ) {
        sideChatCoordinator.startCodeSideChat(code, displayPath, filePath, extension, lineRange, subChat)
    }

    fun historyDeleted() = switchToFreshSession()

    fun openChat(id: String) = sessionOps.openChat(id)

    private fun switchToFreshSession(
        id: String = ChatHistoryService.newChatId(),
        createdAt: Long = System.currentTimeMillis(),
        parentChatId: String? = null,
        toolsOverride: ConversationTools? = null,
        providerSelection: Pair<String?, String?>? = null,
    ) = sessionOps.switchToFreshSession(id, createdAt, parentChatId, toolsOverride, providerSelection)

    private fun startAgentChat(
        childId: String,
        definition: AgentDefinition,
        agentSession: AgentSession,
        spec: String,
        path: Path,
    ) = sessionOps.startAgentChat(childId, definition, agentSession, spec, path)

    private fun syncSessionChrome() {
        toolsButton.set(session.conversationTools)
        val description = toolResolver.describeActive(session.conversationTools, session.activeAgent)
        agentBanner.show(session.agentSession, description, session.effectiveParentChatId)
        ledger.onReturnSummary =
            if (session.agentSession?.parentChatId == null) null else handoffCoordinator::returnSummaryToParent
        composer.footer.showUsage(session.usage)
    }

    private fun refreshContextDisplay(requireAnchored: Boolean = false) {
        val anchored = session.contextMeter.anchor > 0
        val estimated =
            when {
                requireAnchored && !anchored -> 0
                session.messages.isEmpty() -> 0
                else -> session.contextMeter.estimate(session.messages, overheadChars = 0)
            }
        composer.footer.showContext(estimated, contextWindowTokens(), anchored)
    }

    private fun contextWindowTokens(): Int =
        AgentConfigurations
            .getInstance(project)
            .resolve(providerBar.configurationName, providerBar.modelName)
            .contextWindowTokens

    private fun conversationToolsChosen(chosen: ConversationTools) {
        if (chosen.overridden) mcp.selectTools(chosen.mcpTools)
        session.conversationTools = chosen
        syncSessionChrome()
        composer.footer.statusText = chosen.describe() + " It takes effect from the next message."
        saveCurrentChat(active = true)
    }

    private fun applySessionOption(option: SessionOption) {
        conversationToolsChosen(option.applyTo(session.conversationTools))
    }

    private fun addSkill(skill: SkillDefinition) {
        session.addInvokedSkill(skill)
        composer.skillsBar.add(skill)
        syncSessionChrome()
        composer.footer.statusText = "/${skill.name} will be used for the next message, and stays available after it."
        saveCurrentChat(active = true)
    }

    private fun send() = turnSubmitter.send()

    private fun restoreCheckpoint(checkpointHistorySize: Int) = turnSubmitter.restoreCheckpoint(checkpointHistorySize)

    private fun openAgentFile(path: Path? = session.agentSession?.specPath?.let(Path::of)) {
        if (path == null) return
        if (!AgentFiles.open(project, path)) recordError("$path could not be opened.")
    }

    private fun recordError(message: String) {
        ledger.recordEvent(TranscriptTurnSink.Event.Error(message))
    }

    private fun snapshotCurrentSession(): StoredChat? =
        session.toStoredChat(
            rows = ledger.rowsSnapshot,
            configurationName = providerBar.configurationName,
            modelName = providerBar.modelName,
            returns = composer.returnsBar.returns(),
        )

    private fun saveCurrentChat(
        active: Boolean,
        background: Boolean = true,
    ) {
        persistence.save(
            chat = runCatching { snapshotCurrentSession() }.getOrNull(),
            leavingId = session.id,
            fallbackConfiguration = providerBar.configurationName,
            active = active,
            background = background,
        )
    }
}
