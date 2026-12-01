package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.navigation.ChooseByNameContributor
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.ElementDescriptionUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.usageView.UsageViewLongNameLocation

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
