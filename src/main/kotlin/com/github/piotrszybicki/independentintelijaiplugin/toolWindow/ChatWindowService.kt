package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager

@Service(Service.Level.PROJECT)
internal class ChatWindowService(
    private val project: Project,
) {
    private var activePanel: ChatPanel? = null
    internal val approvalIndicator = PendingApprovalIndicator(project)

    var isProjectOpened: Boolean = false
        private set

    fun bindPanel(chatPanel: ChatPanel) {
        activePanel = chatPanel
        Disposer.register(chatPanel) {
            if (activePanel === chatPanel) {
                activePanel = null
            }
        }
        if (isProjectOpened) {
            chatPanel.restoreLastChatNow()
        }
    }

    fun markProjectOpened() {
        ApplicationManager.getApplication().invokeLater({
            isProjectOpened = true
            activePanel?.restoreLastChatNow()
        }, project.disposed)
    }

    fun refreshProviderBar() {
        activePanel?.refreshProviderBar()
    }

    fun openSideChat(
        code: String,
        displayPath: String,
        filePath: String?,
        extension: String,
        lineRange: String,
        subChat: Boolean = false,
    ) {
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID) ?: return
        toolWindow.show {
            val panel = activePanel ?: return@show
            toolWindow.contentManager.contents.firstOrNull { it.component === panel.component }?.let {
                toolWindow.contentManager.setSelectedContent(it)
            }
            panel.startSideChat(code, displayPath, filePath, extension, lineRange, subChat)
        }
    }

    companion object {
        const val TOOL_WINDOW_ID = "AICodingAgent"

        fun getInstance(project: Project): ChatWindowService = project.service()

        fun refreshAllOpenProjects() {
            ProjectManager.getInstance().openProjects.forEach { project ->
                project.serviceIfCreated<ChatWindowService>()?.refreshProviderBar()
            }
        }
    }
}
