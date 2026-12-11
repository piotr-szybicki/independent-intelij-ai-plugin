package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.github.piotrszybicki.independentintelijaiplugin.settings.AICodingAgentSettingsConfigurable
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.ProjectSystemPrompt
import com.intellij.icons.AllIcons
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.event.HierarchyEvent
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

class ChatToolWindowFactory : ToolWindowFactory {
    companion object {
        fun openSideChat(
            project: Project,
            code: String,
            displayPath: String,
            filePath: String?,
            extension: String,
            lineRange: String,
            subChat: Boolean = false,
        ) {
            ChatWindowService.getInstance(project).openSideChat(
                code = code,
                displayPath = displayPath,
                filePath = filePath,
                extension = extension,
                lineRange = lineRange,
                subChat = subChat,
            )
        }

        fun refreshProviderBars() = ChatWindowService.refreshAllOpenProjects()

        internal fun projectOpened(project: Project) {
            ChatWindowService.getInstance(project).markProjectOpened()
        }
    }

    override fun createToolWindowContent(
        project: Project,
        toolWindow: ToolWindow,
    ) {
        val unavailableReason =
            AgentConfigurations.getInstance(project).unavailableReason ?: ProjectSystemPrompt.unavailableReason(project)
        if (unavailableReason != null) {
            val content = ContentFactory.getInstance().createContent(unavailablePanel(unavailableReason), null, false)
            toolWindow.contentManager.addContent(content)
            return
        }

        val chatPanel = ChatPanel(project)
        val content = ContentFactory.getInstance().createContent(chatPanel.component, "Chat", false)
        Disposer.register(content, chatPanel)
        ChatWindowService.getInstance(project).bindPanel(chatPanel)
        toolWindow.contentManager.addContent(content)

        val historyPanel =
            ChatHistoryPanel(
                project = project,
                service = ChatHistoryService.getInstance(project),
                currentId = { chatPanel.currentChatId },
                canDeleteCurrent = { chatPanel.canDeleteCurrentChat },
                onOpen = { id ->
                    chatPanel.openChat(id)
                    toolWindow.contentManager.setSelectedContent(content)
                },
                onCurrentDeleted = { chatPanel.historyDeleted() },
                fallbackConfiguration = { chatPanel.currentConfigurationName },
                onTitleSummarized = { id, title -> chatPanel.onTitleSummarized(id, title) },
            )
        val historyContent = ContentFactory.getInstance().createContent(historyPanel.component, "History", false)
        Disposer.register(historyContent, historyPanel)
        toolWindow.contentManager.addContent(historyContent)
        historyPanel.component.addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L &&
                historyPanel.component.isShowing
            ) {
                historyPanel.refresh()
            }
        }
        toolWindow.setTitleActions(
            listOf(
                DumbAwareAction.create("New Chat", AllIcons.General.Add) {
                    chatPanel.startNewChat()
                    toolWindow.contentManager.setSelectedContent(content)
                },
                DumbAwareAction.create("Settings", AllIcons.General.Settings) {
                    ShowSettingsUtil.getInstance().showSettingsDialog(
                        project,
                        AICodingAgentSettingsConfigurable::class.java,
                    )
                },
            ),
        )
    }

    override fun shouldBeAvailable(project: Project) = true

    private fun unavailablePanel(reason: String): JComponent =
        JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(16)
            add(
                JBLabel(
                    "<html><b>AICodingAgent needs configuration.</b><br/><br/>" +
                        StringUtil.escapeXmlEntities(reason) + "<br/><br/>" +
                        "Fix the problem above, then reopen the project.</html>",
                ).apply { verticalAlignment = SwingConstants.TOP },
                BorderLayout.CENTER,
            )
        }
}
