package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import javax.swing.Icon
import javax.swing.JComponent

internal class PendingApprovalIndicator(
    private val project: Project,
) {
    private var defaultIcon: Icon? = null

    fun update(
        panelComponent: JComponent?,
        count: Int,
        latestTitle: String? = null,
    ) {
        val toolWindow =
            ToolWindowManager.getInstance(project).getToolWindow(ChatWindowService.TOOL_WINDOW_ID) ?: return
        if (defaultIcon == null) {
            defaultIcon = toolWindow.icon
        }
        val targetIcon = if (count > 0) AllIcons.General.BalloonWarning else defaultIcon
        if (targetIcon != null) {
            toolWindow.setIcon(targetIcon)
        }
        if (panelComponent != null) {
            toolWindow.contentManager.contents.firstOrNull { it.component === panelComponent }?.let { content ->
                content.displayName = if (count > 0) "Chat ($count pending)" else "Chat"
            }
        }
        if (count > 0 && !toolWindow.isVisible && latestTitle != null) {
            val notification =
                NotificationGroupManager
                    .getInstance()
                    .getNotificationGroup("AICodingAgent")
                    .createNotification(
                        "Approval required",
                        "AI is waiting for approval: $latestTitle",
                        NotificationType.INFORMATION,
                    )
            notification.addAction(
                NotificationAction.createSimpleExpiring("Open Chat") {
                    toolWindow.show(null)
                },
            )
            notification.notify(project)
        }
    }
}
