package com.scriptacus.riderunrealangelscript.navigation

import com.intellij.codeInsight.hint.HintManager
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.icons.AllIcons
import com.intellij.ide.util.PsiNavigationSupport
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.ex.IdeDocumentHistory
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.FakePsiElement
import com.intellij.psi.util.PsiModificationTracker
import com.scriptacus.riderunrealangelscript.lang.psi.AngelScriptFile
import com.scriptacus.riderunrealangelscript.lang.psi.AngelScriptTypes
import com.scriptacus.riderunrealangelscript.settings.AngelScriptLspSettings
import com.redhat.devtools.lsp4ij.LSPIJUtils
import java.net.URI
import java.nio.file.Paths
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.swing.Icon
import javax.swing.DefaultListCellRenderer
import javax.swing.JLabel
import javax.swing.JList
import java.awt.Component

/** Returns navigation targets without performing navigation during Ctrl-hover. */
class AngelScriptCppNavigationHandler : GotoDeclarationHandler {
    override fun getGotoDeclarationTargets(
        sourceElement: PsiElement?,
        offset: Int,
        editor: Editor?
    ): Array<PsiElement>? {
        if (sourceElement == null || editor == null) return null
        val project = editor.project ?: return null
        if (project.isDisposed) return null
        val sourceFile = sourceElement.containingFile as? AngelScriptFile ?: return null
        val tokenAtOffset = sourceFile.findElementAt(offset)
        val sourceToken = when {
            tokenAtOffset?.node?.elementType == AngelScriptTypes.IDENTIFIER -> tokenAtOffset
            sourceElement.node?.elementType == AngelScriptTypes.IDENTIFIER && sourceElement.textRange.endOffset == offset -> sourceElement
            else -> return null
        }
        val virtualFile = sourceFile.virtualFile ?: return null
        val document = editor.document
        val tokenOffset = sourceToken.textRange.startOffset
        val line = document.getLineNumber(tokenOffset)
        val settings = AngelScriptLspSettings.getInstance().state
        val snapshot = NavigationSnapshot(
            uri = LSPIJUtils.toUri(virtualFile).toString(),
            offset = tokenOffset,
            line = line,
            character = tokenOffset - document.getLineStartOffset(line),
            word = sourceToken.text,
            documentVersion = document.modificationStamp,
            projectVersion = PsiModificationTracker.getInstance(project).modificationCount,
            ignorePatterns = settings.scriptIgnorePatterns.toList(),
            useUnreal = settings.cppNavigationStrategy == AngelScriptLspSettings.CppNavigationStrategy.UNREAL_ENGINE
        )
        val resolver = AngelScriptNavigationResolver.getInstance(project)
        val future = resolver.resolve(snapshot)
        val resolution = completed(future)
        if (resolution != null) {
            if (resolution.status == "excluded") return emptyArray()
            if (resolution.status == "notFound") return null
            if (resolution.status == "usages") {
                return arrayOf(CppNavigationTarget(sourceToken, snapshot.word, tokenOffset) {
                    AngelScriptUsageNavigation.show(editor, snapshot)
                })
            }
            if (resolution.targets.isNotEmpty()) {
                val targets = materialize(editor, resolution.targets)
                if (targets.isNotEmpty()) return targets
            }
        }

        // A cold query may run on the UI thread. The deferred target waits only after an actual navigation action.
        return arrayOf(CppNavigationTarget(sourceToken, snapshot.word, tokenOffset) { requestFocus ->
            navigateWhenReady(editor, snapshot, future, requestFocus)
        })
    }

    private fun completed(future: CompletableFuture<NavigationResolution>): NavigationResolution? =
        if (future.isDone && !future.isCancelled && !future.isCompletedExceptionally) future.getNow(null) else null

    private fun navigateWhenReady(
        editor: Editor,
        snapshot: NavigationSnapshot,
        future: CompletableFuture<NavigationResolution>,
        requestFocus: Boolean
    ) {
        val project = editor.project ?: return
        if (editor.isDisposed || project.isDisposed || editor.document.modificationStamp != snapshot.documentVersion) return
        val caretOffset = editor.caretModel.offset
        val resolver = AngelScriptNavigationResolver.getInstance(project)
        IdeDocumentHistory.getInstance(project).includeCurrentCommandAsNavigation()
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Resolving AngelScript declaration", true) {
            private var resolution: NavigationResolution? = null

            override fun run(indicator: ProgressIndicator) {
                try {
                    while (true) {
                        ProgressManager.checkCanceled()
                        if (project.isDisposed || editor.isDisposed || editor.document.modificationStamp != snapshot.documentVersion) {
                            throw ProcessCanceledException()
                        }
                        try {
                            resolution = future.get(25, TimeUnit.MILLISECONDS)
                            return
                        } catch (_: TimeoutException) {
                            // The background task remains cancellable while LSP/Rider resolves the symbol.
                        }
                    }
                } catch (error: CancellationException) {
                    resolver.cancel(snapshot)
                    throw ProcessCanceledException(error)
                } catch (error: ExecutionException) {
                    resolution = NavigationResolution(if (error.cause is TimeoutException) "timeout" else "error")
                }
            }

            override fun onCancel() {
                resolver.cancel(snapshot)
            }

            override fun onSuccess() {
                if (project.isDisposed || editor.isDisposed || editor.document.modificationStamp != snapshot.documentVersion ||
                    editor.caretModel.offset != caretOffset) return
                val result = resolution ?: return
                if (result.status == "usages") {
                    AngelScriptUsageNavigation.show(editor, snapshot)
                    return
                }
                if (result.status == "unreal") {
                    resolver.navigateWithUnreal(snapshot).thenAccept { opened ->
                        if (!opened) ApplicationManager.getApplication().invokeLater {
                            if (!editor.isDisposed && !project.isDisposed) {
                                HintManager.getInstance().showErrorHint(editor, "Unreal Engine could not open this declaration.")
                            }
                        }
                    }
                    return
                }
                val targets = materialize(editor, result.targets)
                when (targets.size) {
                    0 -> HintManager.getInstance().showErrorHint(editor, failureMessage(result.status))
                    1 -> (targets[0] as CppNavigationTarget).navigate(requestFocus)
                    else -> JBPopupFactory.getInstance().createPopupChooserBuilder(targets.toList())
                        .setTitle("Choose declaration")
                        .setRenderer(object : DefaultListCellRenderer() {
                            override fun getListCellRendererComponent(
                                list: JList<*>?, value: Any?, index: Int, selected: Boolean, focused: Boolean
                            ): Component {
                                val label = super.getListCellRendererComponent(list, value, index, selected, focused) as JLabel
                                val target = value as? CppNavigationTarget
                                if (target != null) {
                                    label.text = target.name + target.locationString?.let { "  ($it)" }.orEmpty()
                                    label.icon = target.getIcon(false)
                                }
                                return label
                            }
                        })
                        .setItemChosenCallback { (it as CppNavigationTarget).navigate(requestFocus) }
                        .createPopup().showInBestPositionFor(editor)
                }
            }
        })
    }

    private fun failureMessage(status: String): String = when (status) {
        "notReady" -> "Code analysis is still preparing this declaration."
        "unavailable" -> "Rider C++ navigation is unavailable. Check that the AngelScript backend plugin is loaded."
        "error" -> "Could not resolve this declaration. Check the AngelScript and Rider backend logs."
        "timeout" -> "Declaration lookup timed out. Try again when code analysis is ready."
        "excluded" -> "The declaration is excluded by AngelScript settings."
        else -> "Cannot find declaration to go to."
    }

    private fun materialize(editor: Editor, destinations: List<NavigationDestination>): Array<PsiElement> {
        val project = editor.project ?: return emptyArray()
        return ReadAction.compute<Array<PsiElement>, RuntimeException> {
            destinations.mapNotNull { destination ->
                val path = if (destination.path.startsWith("file:")) Paths.get(URI(destination.path)).toString() else destination.path
                val file = LocalFileSystem.getInstance().findFileByPath(path.replace('\\', '/')) ?: return@mapNotNull null
                val psiFile = PsiManager.getInstance(project).findFile(file) ?: return@mapNotNull null
                val document = FileDocumentManager.getInstance().getDocument(file) ?: return@mapNotNull null
                val start = if (destination.offset >= 0) destination.offset else {
                    if (destination.line !in 0 until document.lineCount || destination.character < 0) return@mapNotNull null
                    if (destination.character > document.getLineEndOffset(destination.line) - document.getLineStartOffset(destination.line)) return@mapNotNull null
                    document.getLineStartOffset(destination.line) + destination.character
                }
                val end = if (destination.endOffset >= start) destination.endOffset else if (destination.endLine >= 0) {
                    if (destination.endLine !in 0 until document.lineCount || destination.endCharacter < 0) return@mapNotNull null
                    if (destination.endCharacter > document.getLineEndOffset(destination.endLine) - document.getLineStartOffset(destination.endLine)) return@mapNotNull null
                    document.getLineStartOffset(destination.endLine) + destination.endCharacter
                } else start
                if (start !in 0..document.textLength || end !in start..document.textLength) return@mapNotNull null
                CppNavigationTarget(psiFile, destination.displayName, start) { requestFocus ->
                    PsiNavigationSupport.getInstance().createNavigatable(project, file, start).navigate(requestFocus)
                }.withPresentation(destination, end)
            }.toTypedArray()
        }
    }

    private class CppNavigationTarget(
        private val parentElement: PsiElement,
        private val symbolName: String,
        private val targetOffset: Int,
        private val navigateAction: (Boolean) -> Unit
    ) : FakePsiElement() {
        private var destination: NavigationDestination? = null
        private var rangeEnd: Int = targetOffset

        fun withPresentation(target: NavigationDestination, endOffset: Int): CppNavigationTarget {
            destination = target
            rangeEnd = endOffset
            return this
        }

        override fun getParent(): PsiElement = parentElement
        override fun getName(): String = symbolName
        override fun getTextOffset(): Int = targetOffset
        override fun getTextRange(): TextRange = TextRange(targetOffset, rangeEnd)
        override fun getLocationString(): String? = destination?.let { target ->
            listOf(target.qualifiedName, target.signature).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { null }
        }
        override fun isValid(): Boolean = parentElement.isValid
        override fun canNavigate(): Boolean = isValid
        override fun canNavigateToSource(): Boolean = canNavigate()
        override fun getIcon(open: Boolean): Icon? = when (destination?.kind) {
            "class", "type" -> AllIcons.Nodes.Class
            "struct" -> AllIcons.Nodes.Class
            "enum" -> AllIcons.Nodes.Enum
            "enumValue" -> AllIcons.Nodes.Enum
            "namespace" -> AllIcons.Nodes.Package
            "field", "variable" -> AllIcons.Nodes.Field
            "function", "method", "namespaceFunction" -> AllIcons.Nodes.Method
            else -> null
        }

        override fun navigate(requestFocus: Boolean) {
            if (canNavigate()) navigateAction(requestFocus)
        }
    }
}
