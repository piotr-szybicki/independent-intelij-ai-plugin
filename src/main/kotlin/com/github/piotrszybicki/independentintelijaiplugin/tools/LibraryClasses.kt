package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.navigation.ChooseByNameContributor
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.ElementDescriptionUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.usageView.UsageViewLongNameLocation

internal object LibraryClasses {
    data class Suggestion(
        val qualifiedName: String,
        val sourcePath: String,
        val publicImport: String? = null,
    )

    class Candidate(
        val qualifiedName: String,
        val file: PsiFile,
        val virtualFile: VirtualFile,
        val inProject: Boolean,
        val fromSources: Boolean,
        val libraryName: String?,
    )

    sealed interface Resolution {
        class Found(
            val candidate: Candidate,
        ) : Resolution

        class Ambiguous(
            val candidates: List<Candidate>,
        ) : Resolution

        object NotFound : Resolution
    }

    fun resolve(
        project: Project,
        name: String,
        maxCandidates: Int,
        sourcePath: String? = null,
    ): Resolution {
        val trimmed =
            name
                .trim()
                .removeSuffix(".class")
                .removeSuffix(".java")
                .removeSuffix(".kt")
        if (trimmed.isEmpty()) return Resolution.NotFound

        val simpleName = trimmed.substringAfterLast('.')
        val qualified = trimmed.contains('.')

        val index = ProjectFileIndex.getInstance(project)
        val byPath = LinkedHashMap<String, Candidate>()

        for (contributor in ChooseByNameContributor.CLASS_EP_NAME.extensionList) {
            val items =
                runCatching {
                    ReadAction.computeBlocking<Array<NavigationItem>, RuntimeException> {
                        contributor.getItemsByName(simpleName, simpleName, project, true)
                    }
                }.getOrDefault(emptyArray())

            for (item in items) {
                val candidate = describe(project, index, item) ?: continue
                if (qualified) {
                    val matchesName = matchesQualifier(candidate.qualifiedName, trimmed)
                    val matchesPath = matchesPythonPath(candidate.virtualFile.path, simpleName, trimmed)
                    if (!matchesName && !matchesPath) continue
                }
                byPath.putIfAbsent("${candidate.virtualFile.path}:${candidate.qualifiedName}", candidate)
                if (byPath.size >= maxCandidates) break
            }
        }

        if (qualified && byPath.isEmpty()) {
            findPythonModules(project, index, trimmed, simpleName, maxCandidates).forEach { candidate ->
                byPath.putIfAbsent(candidate.virtualFile.path, candidate)
            }
        }

        if (sourcePath != null && byPath.values.none { matchesSourcePath(it.virtualFile.path, sourcePath) }) {
            val indexed =
                try {
                    LibrarySuggestions.indexedPythonClasses(project, index, simpleName)
                } catch (e: ProcessCanceledException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            indexed
                .filter { matchesSourcePath(it.virtualFile.path, sourcePath) }
                .filter { !qualified || matchesQualifier(it.qualifiedName, trimmed) }
                .forEach { byPath.putIfAbsent("${it.virtualFile.path}:${it.qualifiedName}", it) }
        }

        val candidates =
            byPath.values.filter { candidate ->
                sourcePath == null || matchesSourcePath(candidate.virtualFile.path, sourcePath)
            }
        return when {
            candidates.isEmpty() -> Resolution.NotFound
            candidates.size == 1 -> Resolution.Found(candidates.single())
            else ->
                candidates
                    .singleOrNull { it.qualifiedName == trimmed }
                    ?.let { Resolution.Found(it) }
                    ?: Resolution.Ambiguous(candidates)
        }
    }

    private fun matchesQualifier(
        qualifiedName: String,
        requested: String,
    ): Boolean = qualifiedName == requested || qualifiedName.endsWith(".$requested")

    internal fun matchesSourcePath(
        candidatePath: String,
        selectedPath: String,
    ): Boolean = candidatePath == selectedPath.replace('\\', '/')

    internal fun matchesPythonPath(
        path: String,
        simpleName: String,
        requested: String,
    ): Boolean {
        val parts = requested.split('.')
        if (parts.size < 2 || parts.last() != simpleName) return false
        val module = parts.dropLast(1).joinToString("/")
        val normalized = path.replace('\\', '/')
        return listOf("/$module.py", "/$module.pyi", "/$module/__init__.py", "/$module/__init__.pyi")
            .any { normalized.endsWith(it) }
    }

    private fun findPythonModules(
        project: Project,
        index: ProjectFileIndex,
        requested: String,
        simpleName: String,
        maxCandidates: Int,
    ): List<Candidate> =
        ReadAction.computeBlocking<List<Candidate>, RuntimeException> {
            val module = requested.substringBeforeLast('.').substringAfterLast('.')
            val scope = GlobalSearchScope.allScope(project)
            val files =
                listOf("$module.py", "$module.pyi", "__init__.py", "__init__.pyi")
                    .flatMap { FilenameIndex.getVirtualFilesByName(it, scope) }
                    .filter { matchesPythonPath(it.path, simpleName, requested) }
                    .distinctBy { it.path }
            files
                .mapNotNull { vf ->
                    val file = PsiManager.getInstance(project).findFile(vf) ?: return@mapNotNull null
                    if (!declaresPythonClass(file, simpleName)) return@mapNotNull null
                    val inProject = PsiTargets.isInProject(project, file)
                    if (!inProject && !index.isInLibrary(vf)) return@mapNotNull null
                    Candidate(requested, file, vf, inProject, true, libraryNameOf(index, vf))
                }.take(maxCandidates)
        }

    private fun declaresPythonClass(
        file: PsiFile,
        simpleName: String,
    ): Boolean =
        pythonClassPattern(simpleName).findAll(file.text).any { match ->
            val leaf = file.findElementAt(match.range.first) ?: return@any false
            val named = PsiTreeUtil.getParentOfType(leaf, PsiNamedElement::class.java, false)
            named?.name == simpleName
        }

    internal fun pythonClassPattern(simpleName: String): Regex =
        Regex("(?m)^class\\s+${Regex.escape(simpleName)}\\s*(?:\\(|:)")

    private fun describe(
        project: Project,
        index: ProjectFileIndex,
        item: NavigationItem,
    ): Candidate? =
        ReadAction.computeBlocking<Candidate?, RuntimeException> {
            val element = item as? PsiElement ?: return@computeBlocking null

            val target = element.navigationElement ?: element
            val file = target.containingFile ?: element.containingFile ?: return@computeBlocking null
            val vf = file.virtualFile ?: return@computeBlocking null

            val inProject = PsiTargets.isInProject(project, element)
            if (!inProject && !index.isInLibrary(vf)) return@computeBlocking null

            val qualifiedName =
                ElementDescriptionUtil
                    .getElementDescription(element, UsageViewLongNameLocation.INSTANCE)
                    .ifBlank { item.name.orEmpty() }

            Candidate(
                qualifiedName = qualifiedName,
                file = file,
                virtualFile = vf,
                inProject = inProject,
                fromSources = inProject || index.isInLibrarySource(vf) || vf.extension in setOf("py", "pyi"),
                libraryName = libraryNameOf(index, vf),
            )
        }

    private fun libraryNameOf(
        index: ProjectFileIndex,
        vf: VirtualFile,
    ): String? =
        index
            .getOrderEntriesForFile(vf)
            .filterIsInstance<LibraryOrderEntry>()
            .firstNotNullOfOrNull { it.libraryName }
}

internal object LibrarySuggestions {
    fun suggestions(
        project: Project,
        simpleName: String,
    ): List<LibraryClasses.Suggestion> {
        val index = ProjectFileIndex.getInstance(project)
        val results = mutableListOf<LibraryClasses.Suggestion>()
        var failure: Exception? = null
        for (contributor in ChooseByNameContributor.CLASS_EP_NAME.extensionList) {
            try {
                val items =
                    ReadAction.computeBlocking<Array<NavigationItem>, RuntimeException> {
                        contributor.getItemsByName(simpleName, simpleName, project, true)
                    }
                for (item in items) {
                    val suggestion =
                        ReadAction.computeBlocking<LibraryClasses.Suggestion?, RuntimeException> {
                            if (item.name != simpleName) return@computeBlocking null
                            val element = item as? PsiElement ?: return@computeBlocking null
                            val target = element.navigationElement
                            val vf = target.containingFile?.virtualFile ?: return@computeBlocking null
                            if (!index.isInLibrary(vf)) {
                                return@computeBlocking null
                            }
                            val definitionName =
                                ElementDescriptionUtil
                                    .getElementDescription(target, UsageViewLongNameLocation.INSTANCE)
                                    .ifBlank { simpleName }
                            val exposedName =
                                ElementDescriptionUtil
                                    .getElementDescription(element, UsageViewLongNameLocation.INSTANCE)
                            LibraryClasses.Suggestion(
                                definitionName,
                                vf.path,
                                exposedName.takeIf { element != target && it.contains('.') && it != definitionName },
                            )
                        }
                    if (suggestion != null) results.add(suggestion)
                }
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
        }
        try {
            results.addAll(
                indexedPythonClasses(project, index, simpleName)
                    .map { LibraryClasses.Suggestion(it.qualifiedName, it.virtualFile.path) },
            )
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            failure = e
        }
        if (results.isEmpty() && failure != null) throw failure
        return results
    }

    fun indexedPythonClasses(
        project: Project,
        index: ProjectFileIndex,
        simpleName: String,
    ): List<LibraryClasses.Candidate> =
        ReadAction.computeBlocking<List<LibraryClasses.Candidate>, RuntimeException> {
            val candidates = mutableListOf<LibraryClasses.Candidate>()
            PsiSearchHelper.getInstance(project).processAllFilesWithWord(
                simpleName,
                GlobalSearchScope.allScope(project),
                { file ->
                    val vf = file.virtualFile
                    if (vf != null && vf.extension in setOf("py", "pyi") && index.isInLibrary(vf)) {
                        for (match in LibraryClasses.pythonClassPattern(simpleName).findAll(file.text)) {
                            val leaf = file.findElementAt(match.range.first) ?: continue
                            val named = PsiTreeUtil.getParentOfType(leaf, PsiNamedElement::class.java, false)
                            if (named?.name != simpleName) continue
                            val name =
                                ElementDescriptionUtil
                                    .getElementDescription(named, UsageViewLongNameLocation.INSTANCE)
                                    .ifBlank { simpleName }
                            val libraryName =
                                index
                                    .getOrderEntriesForFile(vf)
                                    .filterIsInstance<LibraryOrderEntry>()
                                    .firstNotNullOfOrNull { it.libraryName }
                            candidates.add(LibraryClasses.Candidate(name, file, vf, false, true, libraryName))
                        }
                    }
                    true
                },
                true,
            )
            candidates
        }
}
