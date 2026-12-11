package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpServerConfig
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Dimension
import java.net.URI
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.table.DefaultTableModel

class AddMcpServerDialog(
    initial: McpServerConfig? = null,
) : DialogWrapper(true) {
    private val serverName = JTextField(initial?.name.orEmpty(), 30)
    private val transportCombo = ComboBox(DefaultComboBoxModel(arrayOf(TRANSPORT_HTTP, TRANSPORT_STDIO)))

    private val address = JTextField(initial?.url.orEmpty(), 30)
    private val headers = DefaultTableModel(arrayOf("Header", "Value"), 0)
    private val headersTable = JTable(headers)

    private val commandField = JTextField(initial?.command.orEmpty(), 30)
    private val argsField = JTextField(initial?.args.orEmpty().joinToString(" "), 30)
    private val envModel = DefaultTableModel(arrayOf("Variable", "Value"), 0)
    private val envTable = JTable(envModel)

    private val cardLayout = CardLayout()
    private val transportCards = JPanel(cardLayout)

    init {
        title = if (initial == null) "Add MCP Server" else "Edit MCP Server"
        initial?.headers?.forEach { (key, value) -> headers.addRow(arrayOf(key, value)) }
        initial?.env?.forEach { (key, value) -> envModel.addRow(arrayOf(key, value)) }
        transportCombo.selectedItem = if (initial?.isStdio == true) TRANSPORT_STDIO else TRANSPORT_HTTP
        transportCombo.addActionListener {
            cardLayout.show(transportCards, selectedTransport())
        }
        init()
    }

    override fun createCenterPanel(): JComponent {
        val httpPanel =
            panel {
                row("HTTP address:") { cell(address).align(AlignX.FILL) }
                row("Headers (optional):") {
                    cell(keyValueTablePanel(headersTable, headers, "Add header", "Remove header")).align(AlignX.FILL)
                }
            }
        val stdioPanel =
            panel {
                row("Command:") { cell(commandField).align(AlignX.FILL) }
                row("Arguments (optional):") {
                    cell(argsField).align(AlignX.FILL)
                }.rowComment("Space-separated arguments passed to the command.")
                row("Environment (optional):") {
                    cell(keyValueTablePanel(envTable, envModel, "Add variable", "Remove variable")).align(AlignX.FILL)
                }
            }
        transportCards.add(httpPanel, TRANSPORT_HTTP)
        transportCards.add(stdioPanel, TRANSPORT_STDIO)
        cardLayout.show(transportCards, selectedTransport())

        return panel {
            row("Name:") { cell(serverName).align(AlignX.FILL) }
            row("Transport:") { cell(transportCombo) }
            row { cell(transportCards).align(AlignX.FILL) }
        }
    }

    override fun doValidate(): ValidationInfo? {
        if (serverName.text.isBlank()) return ValidationInfo("Enter a server name.", serverName)
        return if (isStdio()) validateStdio() else validateHttp()
    }

    fun configuration(): McpServerConfig =
        if (isStdio()) {
            McpServerConfig(
                name = serverName.text.trim(),
                command = commandField.text.trim(),
                args =
                    argsField.text
                        .trim()
                        .split(Regex("\\s+"))
                        .filter { it.isNotBlank() },
                env = readTableMap(envModel),
            )
        } else {
            McpServerConfig(
                name = serverName.text.trim(),
                url = address.text.trim(),
                headers = readTableMap(headers),
            )
        }

    private fun isStdio(): Boolean = selectedTransport() == TRANSPORT_STDIO

    private fun selectedTransport(): String = (transportCombo.selectedItem as? String) ?: TRANSPORT_HTTP

    private fun validateHttp(): ValidationInfo? {
        val uri = runCatching { URI(address.text.trim()) }.getOrNull()
        if (uri == null || uri.scheme !in listOf("http", "https") || uri.host == null) {
            return ValidationInfo("Enter a valid HTTP or HTTPS address.", address)
        }
        return validateTableKeys(headersTable, headers, "Header names must be non-empty and unique.")
    }

    private fun validateStdio(): ValidationInfo? {
        if (commandField.text.isBlank()) {
            return ValidationInfo("Enter a command to launch the stdio server.", commandField)
        }
        return validateTableKeys(envTable, envModel, "Environment variable names must be non-empty and unique.")
    }

    private fun validateTableKeys(
        table: JTable,
        model: DefaultTableModel,
        message: String,
    ): ValidationInfo? {
        if (table.isEditing) table.cellEditor.stopCellEditing()
        val keys = (0 until model.rowCount).map { model.getValueAt(it, 0).toString().trim() }
        if (keys.any { it.isEmpty() } || keys.distinct().size != keys.size) {
            return ValidationInfo(message, table)
        }
        return null
    }

    private fun readTableMap(model: DefaultTableModel): Map<String, String> =
        (0 until model.rowCount).associate {
            model.getValueAt(it, 0).toString().trim() to model.getValueAt(it, 1).toString()
        }

    private fun keyValueTablePanel(
        table: JTable,
        model: DefaultTableModel,
        addText: String,
        removeText: String,
    ): JPanel =
        JPanel(BorderLayout()).apply {
            add(
                JScrollPane(table).apply { preferredSize = Dimension(400, 120) },
                BorderLayout.CENTER,
            )
            add(
                JPanel().apply {
                    add(
                        JButton(addText).apply {
                            addActionListener { model.addRow(arrayOf("", "")) }
                        },
                    )
                    add(
                        JButton(removeText).apply {
                            addActionListener {
                                if (table.selectedRow >= 0) model.removeRow(table.selectedRow)
                            }
                        },
                    )
                },
                BorderLayout.SOUTH,
            )
        }

    private companion object {
        const val TRANSPORT_HTTP = "HTTP"
        const val TRANSPORT_STDIO = "stdio (local command)"
    }
}
