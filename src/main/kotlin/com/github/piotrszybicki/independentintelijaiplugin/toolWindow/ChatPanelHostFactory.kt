package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentUsage
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import java.nio.file.Path

internal object ChatPanelHostFactory {
    fun turnCallbacks(
        composer: ChatComposerPanel,
        ledger: TranscriptLedger,
        currentSession: () -> ConversationSession,
        saveCurrentChat: (Boolean) -> Unit,
    ): TurnCoordinator.Callbacks =
        object : TurnCoordinator.Callbacks {
            override fun onBusyChanged(busy: Boolean) {
                composer.setBusy(busy)
                ledger.status.setThinking(busy)
                composer.footer.clearStatus()
            }

            override fun onUsageAdded(reported: AICodingAgentUsage) {
                val session = currentSession()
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
                    anchored = currentSession().contextMeter.anchor > 0,
                )
            }

            override fun saveCurrentChat(active: Boolean) {
                saveCurrentChat(active)
            }
        }

    fun handoffHost(
        saveCurrentChat: (Boolean, Boolean) -> Unit,
        openChat: (String) -> Unit,
        startAgentChat: (String, AgentDefinition, AgentSession, String, Path) -> Unit,
    ): AgentHandoffCoordinator.Host =
        object : AgentHandoffCoordinator.Host {
            override fun saveCurrentChat(
                active: Boolean,
                background: Boolean,
            ) {
                saveCurrentChat(active, background)
            }

            override fun openChat(id: String) {
                openChat(id)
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
        }

    fun sideChatHost(
        saveCurrentChat: (Boolean, Boolean) -> Unit,
        switchToFreshSession: (String?, ConversationTools?, Pair<String?, String?>?) -> Unit,
    ): SideChatCoordinator.Host =
        object : SideChatCoordinator.Host {
            override fun saveCurrentChat(
                active: Boolean,
                background: Boolean,
            ) {
                saveCurrentChat(active, background)
            }

            override fun resetToNewSession(
                parentChatId: String?,
                toolsOverride: ConversationTools?,
                providerSelection: Pair<String?, String?>?,
            ) {
                switchToFreshSession(parentChatId, toolsOverride, providerSelection)
            }
        }
}
