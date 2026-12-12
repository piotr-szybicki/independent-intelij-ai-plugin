package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.ui.ValidationInfo
import javax.swing.JComponent

interface WorkspaceConfigTab {
    val title: String
    val component: JComponent

    fun validate(): ValidationInfo?

    fun applyTo(state: WorkspaceConfigurationState.State)

    fun reloadFromJson(jsonText: String) = Unit
}
