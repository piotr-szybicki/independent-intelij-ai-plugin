package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentCatalog
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentFiles
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentPath
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgent
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentUsage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ShellStreamListener
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.github.piotrszybicki.independentintelijaiplugin.changes.ChangeSessionService
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatTitleSummarizer
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredChat
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredRow
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpService
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import com.github.piotrszybicki.independentintelijaiplugin.settings.ProjectSystemPrompt
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillCatalog
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillDefinition
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillPath
import com.github.piotrszybicki.independentintelijaiplugin.tools.AskTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.AttachLibrarySourcesTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.RunActionTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.RunShellCommandTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.SummarizeTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCatalog
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.awt.BorderLayout
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JComponent
import javax.swing.JPanel

internal class ChatPanel(
    private val project: Project,
) : Disposable,
    ChatPanelActions,
    ChatSideConversation {
    private val chatHistory by lazy { ChatHistoryService.getInstance(project) }
    private val changeSession = ChangeSessionService.getInstance(project)
    private val mcp by lazy { McpService.getInstance(project) }
    private val builtInTools = ToolCatalog.buildAll(project)
    private val shellTool = builtInTools.filterIsInstance<RunShellCommandTool>().firstOrNull()
    private val runActionTool = builtInTools.filterIsInstance<RunActionTool>().firstOrNull()
    private val attachLibrarySourcesTool = builtInTools.filterIsInstance<AttachLibrarySourcesTool>().firstOrNull()
    private val summarizeTool = builtInTools.filterIsInstance<SummarizeTool>().firstOrNull()
    private val titleSummarizer by lazy { ChatTitleSummarizer(project, summarizeTool ?: SummarizeTool(project)) }
    private val autoTitleAttempted = ConcurrentHashMap.newKeySet<String>()
    private val askTool = builtInTools.filterIsInstance<AskTool>().firstOrNull()
    private val restoreStarted = AtomicBoolean(false)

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
            onContinueTurn = { turnCoordinator.continueTurn() },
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
                object : TurnCoordinator.Callbacks {
                    override fun onBusyChanged(busy: Boolean) {
                        composer.setBusy(busy)
                        ledger.status.setThinking(busy)
                        composer.footer.clearStatus()
                    }

                    override fun onUsageAdded(reported: AICodingAgentUsage) {
                        session.usage = session.usage + reported
                        composer.footer.showUsage(session.usage)
                    }

                    override fun onContextUpdated(
                        usedTokens: Int,
                        windowTokens: Int,
                    ) {
                        composer.footer.showContext(
                            used = usedTokens,
                            window = windowTokens,
                            anchored = session.contextMeter.anchor > 0,
                        )
                    }

                    override fun saveCurrentChat(active: Boolean) {
                        this@ChatPanel.saveCurrentChat(active = active)
                    }
                },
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
                object : AgentHandoffCoordinator.Host {
                    override fun saveCurrentChat(
                        active: Boolean,
                        background: Boolean,
                    ) {
                        this@ChatPanel.saveCurrentChat(active = active, background = background)
                    }

                    override fun openChat(id: String) {
                        this@ChatPanel.openChat(id)
                    }

                    override fun launchAgentSession(
                        childId: String,
                        definition: AgentDefinition,
                        session: AgentSession,
                        spec: String,
                        specPath: Path,
                    ) {
                        startAgentChat(childId, definition, session, spec, specPath)
                    }
                },
        )

    private val sideChatCoordinator =
        SideChatCoordinator(
            isBusy = { turnCoordinator.isBusy },
            currentSession = { session },
            isTranscriptEmpty = { ledger.isEmpty },
            providerBar = providerBar,
            composer = composer,
            host =
                object : SideChatCoordinator.Host {
                    override fun saveCurrentChat(
                        active: Boolean,
                        background: Boolean,
                    ) {
                        this@ChatPanel.saveCurrentChat(active = active, background = background)
                    }

                    override fun resetToNewSession(
                        parentChatId: String?,
                        toolsOverride: ConversationTools?,
                        providerSelection: Pair<String?, String?>?,
                    ) {
                        switchToFreshSession(
                            parentChatId = parentChatId,
                            toolsOverride = toolsOverride,
                            providerSelection = providerSelection,
                        )
                    }
                },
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
        shellTool?.bindStreamListener(
            object : ShellStreamListener {
                private var activeHandle: LiveConsoleHandle? = null

                override fun onStarted(
                    context: ToolExecutionContext,
                    pid: Long,
                    onStop: () -> Unit,
                ) {
                    ApplicationManager.getApplication().invokeLater({
                        if (session.id == context.conversationId) {
                            activeHandle = ledger.activeRunningTool?.attachLiveConsole(pid, onStop)
                        }
                    }, project.disposed)
                }

                override fun onOutput(
                    context: ToolExecutionContext,
                    text: String,
                ) {
                    ApplicationManager.getApplication().invokeLater({
                        if (session.id == context.conversationId) {
                            activeHandle?.appendOutput(text)
                        }
                    }, project.disposed)
                }

                override fun onFinished(context: ToolExecutionContext) {
                    ApplicationManager.getApplication().invokeLater({
                        if (session.id == context.conversationId) {
                            activeHandle?.finish()
                            activeHandle = null
                        }
                    }, project.disposed)
                }
            },
        )
        runActionTool?.bindApprovalBroker(turnCoordinator.approvalBroker)
        attachLibrarySourcesTool?.bindApprovalBroker(turnCoordinator.approvalBroker)
        mcp.bindApprovalBroker(turnCoordinator.approvalBroker)
        changeSession.addListener(changeSessionListener)
        providerBar.seedFromDefault()
        syncSessionChrome()
    }

    override fun refreshProviderBar() = providerBar.refresh()

    override fun dispose() {
        turnCoordinator.resetTransientState(cancelActive = true)
        changeSession.removeListener(changeSessionListener)
        saveCurrentChat(active = true, background = false)
    }

    override fun restoreLastChatNow() {
        if (!restoreStarted.compareAndSet(false, true)) return
        ApplicationManager.getApplication().executeOnPooledThread {
            val chat = chatHistory.activeId()?.let { chatHistory.load(it) } ?: return@executeOnPooledThread
            ApplicationManager.getApplication().invokeLater({
                if (session.messages.isEmpty() && ledger.isEmpty) applyStoredChat(chat)
            }, project.disposed)
        }
    }

    override fun startNewChat() {
        if (turnCoordinator.isBusy) return
        saveCurrentChat(active = false)
        switchToFreshSession()
        composer.footer.clearStatus()
        composer.draftText = ""
    }

    override fun startSideChat(
        code: String,
        displayPath: String,
        filePath: String?,
        extension: String,
        lineRange: String,
        subChat: Boolean,
    ) {
        sideChatCoordinator.startCodeSideChat(code, displayPath, filePath, extension, lineRange, subChat)
    }

    fun historyDeleted() {
        switchToFreshSession()
    }

    fun openChat(id: String) {
        if (id == session.id) return
        if (turnCoordinator.isBusy) {
            composer.footer.statusText = "Wait for the current reply to finish before switching chats."
            return
        }

        val outgoing = snapshotCurrentSession()
        ApplicationManager.getApplication().executeOnPooledThread {
            if (outgoing != null) chatHistory.save(outgoing, active = false)
            val chat = chatHistory.load(id)
            ApplicationManager.getApplication().invokeLater({
                if (chat == null) {
                    recordError("That chat could not be opened.")
                } else {
                    applyStoredChat(chat)
                }
            }, project.disposed)
        }
    }

    private fun switchToFreshSession(
        id: String = ChatHistoryService.newChatId(),
        createdAt: Long = System.currentTimeMillis(),
        parentChatId: String? = null,
        toolsOverride: ConversationTools? = null,
        providerSelection: Pair<String?, String?>? = null,
    ) {
        turnCoordinator.resetTransientState(cancelActive = true)
        session =
            ConversationSession.fresh(
                defaultTools = toolsOverride ?: toolResolver.defaultConversationTools(),
                id = id,
                createdAt = createdAt,
                parentChatId = parentChatId,
            )
        if (providerSelection != null) {
            providerBar.setSelection(providerSelection.first, providerSelection.second)
        } else {
            providerBar.seedFromDefault()
        }
        ledger.clear()
        composer.clearPendingInputs()
        syncSessionChrome()
        composer.footer.showContext(0, 0, anchored = false)
    }

    private fun applyStoredChat(chat: StoredChat) {
        turnCoordinator.resetTransientState(cancelActive = true)
        session =
            ConversationSession.fromStored(
                chat = chat,
                defaultTools = toolResolver.defaultConversationTools(),
                resolveAgent = { agentSession ->
                    AgentCatalog.find(project, agentSession.agentName)
                        ?: AgentCatalog.placeholderFor(agentSession.agentName)
                },
            )
        composer.clearPendingInputs()
        composer.returnsBar.set(chat.returns.orEmpty())
        providerBar.setSelection(chat.configurationName, chat.model)
        syncSessionChrome()
        refreshContextDisplay(requireAnchored = true)
        ledger.load(chat.transcript)
        ApplicationManager.getApplication().executeOnPooledThread { chatHistory.setActiveId(chat.id) }
    }

    private fun startAgentChat(
        childId: String,
        definition: AgentDefinition,
        agentSession: AgentSession,
        spec: String,
        path: Path,
    ) {
        val skills = definition.skills.ifEmpty { toolResolver.defaultConversationTools().skills }
        switchToFreshSession(
            id = childId,
            toolsOverride = ConversationTools(skills = skills),
            providerSelection = definition.configurationName to definition.model,
        )
        session.agentSession = agentSession
        session.activeAgent = definition
        syncSessionChrome()
        composer.draftText = ""

        val displayPath = AgentPath.display(project, path)
        val checkpointSize = session.messages.size
        session.messages.add(ChatMessage.text("user", spec))
        ledger.recordUserMessage(
            markdown = "**Specification for @${definition.name}** — `$displayPath`\n\n$spec",
            checkpointHistorySize = checkpointSize,
            promptDraft = spec,
        )
        turnCoordinator.startTurn(0)
        composer.footer.statusText = "@${definition.name} is working from $displayPath."
    }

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

    private fun send() {
        if (turnCoordinator.isBusy) return
        val agents = AgentCatalog.all(project)
        val skills =
            session.pendingInvokedSkills.map {
                OutboundPromptBuilder.SkillBlockInput(it.name, SkillPath.display(project, it.file))
            }
        val returns =
            composer.returnsBar.returns().map { returned ->
                val path = Path.of(returned.path)
                OutboundPromptBuilder.ReturnedSummary(
                    agentName = returned.agentName,
                    displayName = AgentPath.display(project, path),
                    content = AgentFiles.read(path),
                )
            }
        when (
            val decision =
                OutboundPromptBuilder.decide(
                    rawInput = composer.draftText,
                    agents = agents,
                    attachments = composer.attachments.attachments(),
                    skills = skills,
                    returns = returns,
                )
        ) {
            OutboundPromptBuilder.Decision.Empty -> return
            is OutboundPromptBuilder.Decision.BlockedAgentMention -> composer.footer.statusText = decision.reason
            is OutboundPromptBuilder.Decision.StartDraftHandoff ->
                if (handoffCoordinator.beginDraftHandoff(decision.agent)) composer.draftText = ""
            is OutboundPromptBuilder.Decision.StartDirectAgent ->
                handoffCoordinator.startDirectAgent(decision.agent, decision.instructions)
            is OutboundPromptBuilder.Decision.ApplySessionOption -> {
                applySessionOption(decision.option)
                composer.draftText = ""
            }
            is OutboundPromptBuilder.Decision.SendTurn -> submitTurn(decision)
        }
    }

    private fun submitTurn(decision: OutboundPromptBuilder.Decision.SendTurn) {
        if (decision.unreadableReturns.isNotEmpty()) {
            recordError("Nothing could be read from ${decision.unreadableReturns.joinToString(", ")}.")
        }
        if (decision.apiMessage.isEmpty() && decision.displayMarkdown.isEmpty()) return

        val sizeBeforeTurn = session.messages.size
        session.messages.add(ChatMessage.text("user", decision.apiMessage))
        ledger.recordUserMessage(
            markdown = decision.displayMarkdown,
            checkpointHistorySize = sizeBeforeTurn,
            promptDraft = decision.promptDraft,
        )
        session.promptHistory.record(decision.promptDraft)
        composer.draftText = ""
        composer.clearPendingInputs()
        session.clearInvokedSkills()
        turnCoordinator.startTurn(sizeBeforeTurn)
    }

    private fun restoreCheckpoint(checkpointHistorySize: Int) {
        if (turnCoordinator.isBusy) {
            composer.footer.statusText = "Wait for the current reply to finish before restoring a checkpoint."
            return
        }
        val checkpoint =
            ledger.rollbackToCheckpoint(checkpointHistorySize) {
                if (checkpointHistorySize > session.messages.size) {
                    recordError(
                        "This checkpoint is no longer available because the older conversation was compacted.",
                    )
                    false
                } else {
                    ChatDialogs.confirmRestoreCheckpoint(project)
                }
            } ?: return

        session.rollbackMessagesTo(checkpointHistorySize)
        session.raisedMaxTokens = 0
        session.contextMeter.reset()
        turnCoordinator.resetTransientState()
        refreshContextDisplay()
        composer.draftText = checkpoint.promptDraft ?: checkpoint.text
        composer.focusInput()
        composer.footer.statusText = "Restored conversation to this prompt. Edit it and send it again."
        if (ledger.isEmpty) {
            session.summarizedTitle = null
            autoTitleAttempted.remove(session.id)
            chatHistory.delete(session.id)
        } else {
            saveCurrentChat(active = true)
        }
    }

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
        val chat = runCatching { snapshotCurrentSession() }.getOrNull()
        val leaving = session.id
        val fallbackConfig = providerBar.configurationName
        val write =
            Runnable {
                when {
                    chat != null -> {
                        chatHistory.save(chat, active)
                        if (background) maybeSummarizeTitle(chat, fallbackConfig)
                    }
                    !active && chatHistory.activeId() == leaving -> chatHistory.setActiveId(null)
                }
            }
        if (background) ApplicationManager.getApplication().executeOnPooledThread(write) else write.run()
    }

    private fun maybeSummarizeTitle(
        chat: StoredChat,
        fallbackConfiguration: String,
    ) {
        if (chat.titleSummarized) return
        val hasUser = chat.transcript.any { it.kind == StoredRow.USER && it.text.isNotBlank() }
        val hasAssistant = chat.transcript.any { it.kind == StoredRow.ASSISTANT && it.text.isNotBlank() }
        if (!hasUser || !hasAssistant) return
        if (!autoTitleAttempted.add(chat.id)) return

        titleSummarizer
            .summarize(chat, fallbackConfiguration)
            .onSuccess { summarized ->
                if (chatHistory.updateTitle(chat.id, summarized, summarized = true)) {
                    ApplicationManager.getApplication().invokeLater({
                        onTitleSummarized(chat.id, summarized)
                    }, project.disposed)
                }
            }
    }
}
