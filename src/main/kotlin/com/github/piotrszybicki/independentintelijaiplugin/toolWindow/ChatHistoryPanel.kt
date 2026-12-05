package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryEntry
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryHierarchy
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.EmptyIcon
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

internal class ChatHistoryPanel(
    private val project: Project,
    private val service: ChatHistoryService,
    private val currentId: () -> String,
    private val canDeleteCurrent: () -> Boolean,
    private val onOpen: (String) -> Unit,
    private val onCurrentDeleted: () -> Unit,
) {
    private val model = DefaultListModel<ChatHistoryEntry>()
    private val list = JBList(model)
    private val search = JTextField()
    private var separatorBefore = emptySet<String>()
    private val delete = JButton("Delete")
    private val deleteAll = JButton("Delete All")
    val component = JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(8)))

    init {
        component.border = JBUI.Borders.empty(8)
        search.toolTipText = "Search chat history"
        component.add(search, BorderLayout.NORTH)
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.emptyText.text = "No saved chats found"
        list.cellRenderer =
            object : ColoredListCellRenderer<ChatHistoryEntry>() {
                override fun customizeCellRenderer(
                    list: JList<out ChatHistoryEntry>,
                    value: ChatHistoryEntry,
                    index: Int,
                    selected: Boolean,
                    hasFocus: Boolean,
                ) {
                    val chat = value.chat
                    border =
                        if (chat.id in separatorBefore) {
                            BorderFactory.createCompoundBorder(
                                JBUI.Borders.customLineTop(ChatColors.separator),
                                JBUI.Borders.emptyTop(4),
                            )
                        } else {
                            JBUI.Borders.empty()
                        }
                    icon = if (chat.id == currentId()) AllIcons.Actions.Forward else EmptyIcon.ICON_16
                    if (value.depth > 0) {
                        append("    ".repeat(value.depth - 1))
                        append("\u21B3  ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    }
                    chat.agentName?.let {
                        append("@$it  ", SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, ChatColors.accent))
                    }
                    append(chat.title)
                    append(
                        "  ${DateFormatUtil.formatPrettyDateTime(chat.updatedAt)}",
                        SimpleTextAttributes.GRAYED_ATTRIBUTES,
                    )
                }
            }
        component.add(JBScrollPane(list), BorderLayout.CENTER)
        val actions = JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0))
        actions.add(delete)
        actions.add(deleteAll)
        component.add(actions, BorderLayout.SOUTH)
        search.document.addDocumentListener(
            object : DocumentListener {
                override fun insertUpdate(e: DocumentEvent) = refresh()

                override fun removeUpdate(e: DocumentEvent) = refresh()

                override fun changedUpdate(e: DocumentEvent) = refresh()
            },
        )
        list.addListSelectionListener { delete.isEnabled = list.selectedValue != null }
        list.addMouseListener(
            object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    val index = list.locationToIndex(e.point)
                    if (e.clickCount == 2 && index >= 0 && list.getCellBounds(index, index).contains(e.point)) {
                        openSelected()
                    }
                }
            },
        )
        list.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openChat")
        list.actionMap.put(
            "openChat",
            object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent) = openSelected()
            },
        )
        list.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "deleteChat")
        list.actionMap.put(
            "deleteChat",
            object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent) = deleteSelected()
            },
        )
        delete.addActionListener { deleteSelected() }
        deleteAll.addActionListener {
            val count = service.chats().size
            if (
                count > 0 &&
                allowDeleteCurrent() &&
                Messages.showYesNoDialog(
                    project,
                    "Delete all $count saved ${if (count == 1) "chat" else "chats"}? This cannot be undone.",
                    "Delete Chat History",
                    Messages.getWarningIcon(),
                ) == Messages.YES
            ) {
                service.deleteAll()
                onCurrentDeleted()
                refresh()
            }
        }
        refresh()
    }

    fun refresh() {
        val selectedId = list.selectedValue?.chat?.id ?: currentId()
        val chats = service.chats()
        val query = search.text.trim()
        val entries = mutableListOf<ChatHistoryEntry>()
        val separators = mutableSetOf<String>()
        var group = 0
        var previousVisibleGroup = 0
        ChatHistoryHierarchy.arrange(chats).forEach { entry ->
            if (entry.depth == 0) group++
            val searchText = listOfNotNull(entry.chat.agentName, entry.chat.title).joinToString(" ")
            if (query.isEmpty() || searchText.contains(query, ignoreCase = true)) {
                if (entries.isNotEmpty() && group != previousVisibleGroup) separators += entry.chat.id
                entries += entry
                previousVisibleGroup = group
            }
        }
        separatorBefore = separators
        model.clear()
        entries.forEach { model.addElement(it) }
        entries.indexOfFirst { it.chat.id == selectedId }.takeIf { it >= 0 }?.let { list.selectedIndex = it }
        delete.isEnabled = list.selectedValue != null
        deleteAll.isEnabled = chats.isNotEmpty()
    }

    private fun openSelected() {
        list.selectedValue?.let { onOpen(it.chat.id) }
    }

    private fun allowDeleteCurrent(): Boolean {
        if (canDeleteCurrent()) return true
        Messages.showInfoMessage(
            project,
            "Wait for the current reply to finish before deleting this chat.",
            "Chat History",
        )
        return false
    }

    private fun deleteSelected() {
        val victim = list.selectedValue ?: return
        if (victim.chat.id == currentId() && !allowDeleteCurrent()) return
        service.delete(victim.chat.id)
        if (victim.chat.id == currentId()) onCurrentDeleted()
        refresh()
    }
}
