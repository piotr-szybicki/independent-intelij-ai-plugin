package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.changes.ChangeSessionService
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManager
import com.intellij.diff.DiffRequestPanel
import com.intellij.diff.chains.DiffRequestChain
import com.intellij.diff.merge.MergeRequest
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.ide.IdeEventQueue
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.SwingUtilities

class ChangesBarTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testClickingChangedFileRowOnRawEdtOpensDiffWithoutReadAccessException() {
        val shownRequests = CopyOnWriteArrayList<DiffRequest>()
        installRecordingDiffManager(shownRequests)

        val file = createTrackedChangedFile("changed.txt", "before", "after")
        val session = ChangeSessionService.getInstance(project)
        val statuses = CopyOnWriteArrayList<String>()

        SwingUtilities.invokeAndWait {
            val bar = ChangesBar(project, session, statuses::add) {}
            bar.update(session.changedFileCount)
            clickFileRow(bar.component, file.name)
        }

        assertEmpty(statuses)
        assertEquals(1, shownRequests.size)
        val request = shownRequests.single() as SimpleDiffRequest
        assertEquals("AI changes: changed.txt", request.title)
    }

    fun testClickingDeletedFileRowOnRawEdtReportsMissingFileStatus() {
        val shownRequests = CopyOnWriteArrayList<DiffRequest>()
        installRecordingDiffManager(shownRequests)

        val file = createTrackedDeletedFile("deleted.txt", "before")
        val session = ChangeSessionService.getInstance(project)
        val statuses = CopyOnWriteArrayList<String>()

        SwingUtilities.invokeAndWait {
            val bar = ChangesBar(project, session, statuses::add) {}
            bar.update(session.changedFileCount)
            clickFileRow(bar.component, file.name)
        }

        assertEquals(listOf("deleted.txt is no longer there."), statuses)
        assertEmpty(shownRequests)
    }

    fun testApprovingChangesFromBarOnRawEdtClearsTrackedFiles() {
        createTrackedChangedFile("approved.txt", "before", "after")
        val session = ChangeSessionService.getInstance(project)

        SwingUtilities.invokeAndWait {
            val bar = ChangesBar(project, session, {}) {}
            bar.update(session.changedFileCount)
            clickButton(findButton(bar.component, "Approve"))
        }

        assertEquals(0, session.changedFileCount)
    }

    fun testRevertingChangesFromBarOnRawEdtRestoresBaseline() {
        val file = createTrackedChangedFile("reverted.txt", "before", "after")
        val session = ChangeSessionService.getInstance(project)

        TestDialogManager.setTestDialog(TestDialog.YES)
        try {
            SwingUtilities.invokeAndWait {
                val bar = ChangesBar(project, session, {}) {}
                bar.update(session.changedFileCount)
                clickButton(findButton(bar.component, "Revert"))
            }
        } finally {
            TestDialogManager.setTestDialog(TestDialog.DEFAULT)
        }

        assertEquals(0, session.changedFileCount)
        val currentText =
            ReadAction.computeBlocking<String, RuntimeException> {
                requireNotNull(FileDocumentManager.getInstance().getDocument(file)).text
            }
        assertEquals("before", currentText)
    }

    private fun clickFileRow(
        root: Component,
        fileName: String,
    ) {
        val row = findRowForFile(root, fileName)
        row.setSize(200, 24)
        val event =
            MouseEvent(
                row,
                MouseEvent.MOUSE_CLICKED,
                System.currentTimeMillis(),
                0,
                2,
                2,
                1,
                false,
                MouseEvent.BUTTON1,
            )
        IdeEventQueue.getInstance().dispatchEvent(event)
    }

    private fun clickButton(button: JButton) {
        button.setSize(80, 24)
        val now = System.currentTimeMillis()
        val queue = IdeEventQueue.getInstance()
        queue.dispatchEvent(
            MouseEvent(
                button,
                MouseEvent.MOUSE_PRESSED,
                now,
                MouseEvent.BUTTON1_DOWN_MASK,
                2,
                2,
                1,
                false,
                MouseEvent.BUTTON1,
            ),
        )
        queue.dispatchEvent(
            MouseEvent(
                button,
                MouseEvent.MOUSE_RELEASED,
                now + 10,
                0,
                2,
                2,
                1,
                false,
                MouseEvent.BUTTON1,
            ),
        )
    }

    private fun findButton(
        root: Component,
        label: String,
    ): JButton =
        findComponents(root)
            .filterIsInstance<JButton>()
            .first { it.text == label }

    private fun installRecordingDiffManager(shownRequests: MutableList<DiffRequest>) {
        val realDiffManager = DiffManager.getInstance()
        ApplicationManager.getApplication().replaceService(
            DiffManager::class.java,
            object : DiffManager() {
                override fun showDiff(
                    project: Project?,
                    request: DiffRequest,
                ) {
                    shownRequests.add(request)
                }

                override fun showDiff(
                    project: Project?,
                    request: DiffRequest,
                    hints: DiffDialogHints,
                ) {
                    shownRequests.add(request)
                }

                override fun showDiff(
                    project: Project?,
                    chain: DiffRequestChain,
                    hints: DiffDialogHints,
                ) = realDiffManager.showDiff(project, chain, hints)

                override fun createRequestPanel(
                    project: Project?,
                    parent: Disposable,
                    window: Window?,
                ): DiffRequestPanel = realDiffManager.createRequestPanel(project, parent, window)

                override fun showMerge(
                    project: Project?,
                    request: MergeRequest,
                ) = realDiffManager.showMerge(project, request)
            },
            testRootDisposable,
        )
    }

    private fun createTrackedChangedFile(
        name: String,
        before: String,
        after: String,
    ): VirtualFile {
        val vf = createLocalVirtualFile(name, before)
        ApplicationManager.getApplication().invokeAndWait {
            val session = ChangeSessionService.getInstance(project)
            val document = requireNotNull(FileDocumentManager.getInstance().getDocument(vf))
            session.beginCapture()
            try {
                WriteCommandAction.runWriteCommandAction(
                    project,
                    "Edit",
                    null,
                    Runnable { document.setText(after) },
                )
            } finally {
                session.endCapture()
            }
        }
        return vf
    }

    private fun createTrackedDeletedFile(
        name: String,
        before: String,
    ): VirtualFile {
        val vf = createLocalVirtualFile(name, before)
        ApplicationManager.getApplication().invokeAndWait {
            val session = ChangeSessionService.getInstance(project)
            WriteCommandAction.runWriteCommandAction(project) {
                session.trackDeletion(vf) {
                    vf.delete(this)
                }
            }
        }
        return vf
    }

    private fun createLocalVirtualFile(
        name: String,
        content: String,
    ): VirtualFile {
        val directory = Files.createTempDirectory("changes-bar-test")
        val path = Files.writeString(directory.resolve(name), content)
        path.toFile().deleteOnExit()
        directory.toFile().deleteOnExit()

        var file: VirtualFile? = null
        ApplicationManager.getApplication().invokeAndWait {
            file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)
        }
        return requireNotNull(file)
    }

    private fun findRowForFile(
        root: Component,
        fileName: String,
    ): Component =
        findComponents(root).first { component ->
            component.mouseListeners.isNotEmpty() &&
                component !is JButton &&
                (component as? JComponent)?.toolTipText?.contains(fileName) == true
        }

    private fun findComponents(root: Component): List<Component> {
        val result = mutableListOf(root)
        if (root is Container) {
            root.components.forEach { child -> result.addAll(findComponents(child)) }
        }
        return result
    }
}
