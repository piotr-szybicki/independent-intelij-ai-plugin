package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.settings.AICodingAgentSettingsConfigurable
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages

internal object ChatDialogs {
    fun confirmRestoreCheckpoint(project: Project): Boolean =
        Messages.showYesNoDialog(
            project,
            "This removes this prompt and everything after it from the conversation. The prompt will " +
                "be placed in the composer so you can edit and send it again.",
            "Restore Conversation Here",
            "Restore and Edit",
            "Cancel",
            Messages.getWarningIcon(),
        ) == Messages.YES

    fun promptForMissingApiKey(
        project: Project,
        configuration: AgentConfiguration,
    ) {
        val message =
            configuration.tokenEnvVar?.let { variable ->
                "The \"${configuration.name}\" configuration reads its token from the $variable " +
                    "environment variable, which is empty or undefined. Set it and restart the IDE, " +
                    "which only sees the variables it was launched with."
            } ?: (
                "The \"${configuration.name}\" configuration in ${AgentConfiguration.FILE_NAME} has " +
                    "no token. Put one there, or write \$NAME to read it from an environment variable."
            )

        val openSettings =
            Messages.showYesNoDialog(
                project,
                message,
                "API Key Missing",
                "Open Settings",
                "Cancel",
                Messages.getWarningIcon(),
            )
        if (openSettings == Messages.YES) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, AICodingAgentSettingsConfigurable::class.java)
        }
    }
}
