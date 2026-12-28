package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationState
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project

object ToolCatalog {
    class Entry(
        val name: String,
        val category: ToolCategory,
        val create: (Project) -> AICodingAgentTool,
    )

    val entries: List<Entry> =
        listOf(
            Entry("ask", ToolCategory.SUPPORT, { AskTool() }),
            Entry("web_fetch", ToolCategory.READ, { WebFetchTool() }),
            Entry("web_search", ToolCategory.READ, ::TavilySearchTool),
            Entry("list_directory", ToolCategory.READ, ::ListDirectoryTool),
            Entry("read_project_file", ToolCategory.READ, ::ReadProjectFileTool),
            Entry("read_library_class", ToolCategory.READ, ::ReadLibraryClassTool),
            Entry("get_file_structure", ToolCategory.READ, { GetFileStructureTool(it) }),
            Entry("get_file_problems", ToolCategory.READ, { GetFileProblemsTool(it) }),
            Entry("get_class_structure", ToolCategory.READ, ::GetClassStructureTool),
            Entry("attach_library_sources", ToolCategory.READ, ::AttachLibrarySourcesTool),
            Entry("find_in_files", ToolCategory.NAVIGATE, ::FindInFilesTool),
            Entry("find_by_name", ToolCategory.NAVIGATE, ::FindByNameTool),
            Entry("find_usages", ToolCategory.NAVIGATE, ::FindUsagesTool),
            Entry("find_implementations", ToolCategory.NAVIGATE, ::FindImplementationsTool),
            Entry("get_symbol_info", ToolCategory.NAVIGATE, ::GetSymbolInfoTool),
            Entry("git_status", ToolCategory.VCS, ::GitStatusTool),
            Entry("git_diff", ToolCategory.VCS, ::GitDiffTool),
            Entry("git_log", ToolCategory.VCS, ::GitLogTool),
            Entry("git_blame", ToolCategory.VCS, ::GitBlameTool),
            Entry("analyse_and_fix", ToolCategory.EDIT, ::AnalyseAndFixTool),
            Entry("edit_file_lines", ToolCategory.EDIT, ::EditFileLinesTool),
            Entry("create_file", ToolCategory.EDIT, ::CreateFileTool),
            Entry("move_file", ToolCategory.EDIT, ::MoveFileTool),
            Entry("delete_file", ToolCategory.EDIT, ::DeleteFileTool),
            Entry("rename_symbol", ToolCategory.EDIT, ::RenameSymbolTool),
            Entry("safe_delete", ToolCategory.EDIT, ::SafeDeleteTool),
            Entry("run_action", ToolCategory.RUN, ::RunActionTool),
            Entry("run_shell_command", ToolCategory.RUN, ::RunShellCommandTool),
            Entry("send_shell_input", ToolCategory.RUN, ::SendShellInputTool),
            Entry("toggle_breakpoint", ToolCategory.DEBUG, ::ToggleBreakpointTool),
            Entry("start_debug_configuration", ToolCategory.DEBUG, ::StartDebugConfigurationTool),
            Entry("await_breakpoint", ToolCategory.DEBUG, ::AwaitBreakpointTool),
            Entry("debugger_action", ToolCategory.DEBUG, ::DebuggerActionTool),
            Entry("evaluate_expression", ToolCategory.DEBUG, ::EvaluateExpressionTool),
            Entry("summarize", ToolCategory.SUPPORT, ::SummarizeTool),
            Entry("decide", ToolCategory.SUPPORT, ::DecisionTool),
        )

    fun buildAll(project: Project): List<AICodingAgentTool> =
        entries.map { entry ->
            entry.create(project).also {
                if (it.name != entry.name) {
                    log.error("Tool catalog calls this tool '${entry.name}', but it calls itself '${it.name}'")
                }
            }
        }

    fun enabledIn(
        project: Project,
        tools: List<AICodingAgentTool>,
    ): List<AICodingAgentTool> {
        val enabled = parse(WorkspaceConfigurationState.getInstance(project).state.enabledTools)
        return tools.filter { it.name in enabled }
    }

    fun parse(value: String): Set<String> {
        val known = entries.mapTo(mutableSetOf()) { it.name }
        return value.split(',').map { ToolNames.current(it.trim()) }.filterTo(mutableSetOf()) { it in known }
    }

    fun format(names: Collection<String>): String = entries.filter { it.name in names }.joinToString(",") { it.name }

    private val log = Logger.getInstance(ToolCatalog::class.java)
}
