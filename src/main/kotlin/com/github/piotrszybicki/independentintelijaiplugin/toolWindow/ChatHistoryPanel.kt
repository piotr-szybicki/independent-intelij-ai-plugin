package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryEntry
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryHierarchy
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatTitleSummarizer
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.ConcurrentHashMap
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JPanel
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
    private val fallbackConfiguration: () -> String = { "" },
    private val onTitleSummarized: (String, String) -> Unit = { _, _ -> },
    private val titleSummarizer: ChatTitleSummarizer = ChatTitleSummarizer(project),
) : Disposable {
    private val model = DefaultListModel<ChatHistoryEntry>()
    private val list = JBList(model)
    private val search = SearchTextField(false)
    private var separatorBefore = emptySet<String>()
    private val summarizingIds = ConcurrentHashMap.newKeySet<String>()
    private val statusLabel =
        JBLabel().apply {
            font = JBFont.small()
            foreground = ChatColors.muted
        }
    private val summarize =
        JButton("Summarize").apply {
            name = "history.summarizeButton"
            toolTipText = "Generate a clearer title for the selected conversation using the summarizer"
        }
    private val delete =
        JButton("Delete").apply {
            name = "history.deleteButton"
        }
    private val deleteAll =
        JButton("Delete All").apply {
            name = "history.deleteAllButton"
        }

    private val historyChangeListener: () -> Unit = {
        ApplicationManager.getApplication().invokeLater({
            if (component.isShowing) refresh()
        }, project.disposed)
    }

    val component = JPanel(BorderLayout())

    init {
        component.isOpaque = true
        component.background = ChatColors.background

        search.textEditor.emptyText.text = "Search conversations…"
        search.textEditor.toolTipText = "Search chat history by title or agent"
        val header =
            JPanel(BorderLayout()).apply {
                isOpaque = true
                background = ChatColors.background
                border =
                    BorderFactory.createCompoundBorder(
                        JBUI.Borders.customLineBottom(ChatColors.separator),
                        JBUI.Borders.empty(8, 8, 8, 8),
                    )
                add(search, BorderLayout.CENTER)
            }
        component.add(header, BorderLayout.NORTH)

        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.emptyText.text = "No saved chats found"
        list.background = ChatColors.background
        list.border = JBUI.Borders.empty(4, 0)
        list.cellRenderer =
            ChatHistoryCellRenderer(
                currentId = currentId,
                separatorBefore = { separatorBefore },
                summarizingIds = { summarizingIds },
            )
        val scroll =
            JBScrollPane(list).apply {
                border = JBUI.Borders.empty()
                viewport.background = ChatColors.background
                background = ChatColors.background
            }
        component.add(scroll, BorderLayout.CENTER)

        val buttons =
            JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(summarize)
                add(delete)
                add(deleteAll)
            }
        val footer =
            JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = true
                background = ChatColors.background
                border =
                    BorderFactory.createCompoundBorder(
                        JBUI.Borders.customLineTop(ChatColors.separator),
                        JBUI.Borders.empty(6, 8),
                    )
                add(statusLabel, BorderLayout.CENTER)
                add(buttons, BorderLayout.EAST)
            }
        component.add(footer, BorderLayout.SOUTH)

        search.addDocumentListener(
            object : DocumentListener {
                override fun insertUpdate(e: DocumentEvent) = refresh()

                override fun removeUpdate(e: DocumentEvent) = refresh()

                override fun changedUpdate(e: DocumentEvent) = refresh()
            },
        )
        list.addListSelectionListener { updateActionStates() }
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
        summarize.addActionListener { summarizeSelected() }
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
                statusLabel.text = ""
                refresh()
            }
        }
        service.addChangeListener(historyChangeListener)
        refresh()
    }

    override fun dispose() {
        service.removeChangeListener(historyChangeListener)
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
            val subLabel = if (entry.isSubConversation) "sub-chat" else null
            val searchText = listOfNotNull(entry.chat.agentName, subLabel, entry.chat.title).joinToString(" ")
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
        updateActionStates(totalChats = chats.size)
    }

    private fun updateActionStates(totalChats: Int = service.chats().size) {
        val selected = list.selectedValue
        val busy = selected != null && selected.chat.id in summarizingIds
        summarize.isEnabled = selected != null && !busy
        delete.isEnabled = selected != null
        deleteAll.isEnabled = totalChats > 0
    }

    private fun summarizeSelected() {
        val target = list.selectedValue ?: return
        val chatId = target.chat.id
        if (!summarizingIds.add(chatId)) return

        statusLabel.text = "Summarizing title…"
        updateActionStates()
        list.repaint()

        val fallbackConfig = fallbackConfiguration()
        ApplicationManager.getApplication().executeOnPooledThread {
            val stored = service.load(chatId)
            val result =
                if (stored == null) {
                    Result.failure(IllegalStateException("Could not load that conversation."))
                } else {
                    titleSummarizer.summarize(stored, fallbackConfig)
                }

            val updatedTitle =
                result.getOrNull()?.takeIf { newTitle ->
                    service.updateTitle(chatId, newTitle, summarized = true)
                }

            ApplicationManager.getApplication().invokeLater({
                summarizingIds.remove(chatId)
                if (updatedTitle != null) {
                    onTitleSummarized(chatId, updatedTitle)
                    statusLabel.text = "Title updated."
                } else {
                    val reason = result.exceptionOrNull()?.message ?: "Could not summarize title."
                    statusLabel.text = reason
                }
                refresh()
            }, project.disposed)
        }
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
        statusLabel.text = ""
        refresh()
    }
}
