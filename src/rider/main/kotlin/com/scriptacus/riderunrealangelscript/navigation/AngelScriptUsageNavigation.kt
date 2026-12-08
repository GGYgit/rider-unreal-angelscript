package com.scriptacus.riderunrealangelscript.navigation

import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.codeInsight.hint.HintManager
import com.intellij.psi.PsiDocumentManager
import com.redhat.devtools.lsp4ij.features.references.LSPReferenceParams
import com.redhat.devtools.lsp4ij.features.references.LSPReferenceSupport
import com.redhat.devtools.lsp4ij.usages.LSPUsageType
import com.redhat.devtools.lsp4ij.usages.LSPUsagesManager
import com.redhat.devtools.lsp4ij.usages.LocationData
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Called only after a declaration navigation action, never while computing hover targets. */
internal object AngelScriptUsageNavigation {
    fun show(editor: Editor, snapshot: NavigationSnapshot) {
        val project = editor.project ?: return
        if (project.isDisposed || editor.isDisposed || editor.document.modificationStamp != snapshot.documentVersion) return
        val file = PsiDocumentManager.getInstance(project).getPsiFile(editor.document) ?: return
        // LSP4IJ 0.19 caches references by offset, without includeDeclaration or other files' edits.
        // Keep this action's request independent of Find Usages and refresh workspace results on each click.
        val support = LSPReferenceSupport(file)
        val caretOffset = editor.caretModel.offset
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Finding AngelScript usages", true) {
            private var locations: List<LocationData>? = null
            private var failure: String? = null

            override fun run(indicator: ProgressIndicator) {
                val params = LSPReferenceParams(TextDocumentIdentifier(), Position(snapshot.line, snapshot.character), snapshot.offset)
                params.context.isIncludeDeclaration = false
                try {
                    val future = ReadAction.compute<CompletableFuture<List<LocationData>>, RuntimeException> {
                        support.getReferences(params)
                    }
                    while (true) {
                        ProgressManager.checkCanceled()
                        if (project.isDisposed || editor.isDisposed || editor.document.modificationStamp != snapshot.documentVersion) {
                            throw ProcessCanceledException()
                        }
                        try {
                            locations = future.get(25, TimeUnit.MILLISECONDS)
                            return
                        } catch (_: TimeoutException) {
                            // Workspace searches remain cancellable without holding a read lock.
                        }
                    }
                } catch (error: CancellationException) {
                    throw ProcessCanceledException(error)
                } catch (_: ExecutionException) {
                    failure = "Could not find AngelScript usages. Check the language server connection."
                } finally {
                    support.cancel()
                }
            }

            override fun onCancel() { support.cancel() }

            override fun onSuccess() {
                if (project.isDisposed || editor.isDisposed || editor.document.modificationStamp != snapshot.documentVersion ||
                    editor.caretModel.offset != caretOffset) return
                failure?.let { HintManager.getInstance().showErrorHint(editor, it); return }
                val context = SimpleDataContext.builder()
                    .add(CommonDataKeys.PROJECT, project)
                    .add(CommonDataKeys.EDITOR, editor)
                    .add(CommonDataKeys.PSI_FILE, file)
                    .build()
                LSPUsagesManager.getInstance(project).findShowUsagesInPopup(
                    locations.orEmpty(), LSPUsageType.References, context, null
                )
            }
        })
    }
}
