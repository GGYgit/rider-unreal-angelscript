package com.scriptacus.riderunrealangelscript.navigation

import com.google.gson.JsonParser
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.scriptacus.riderunrealangelscript.bridge.NativeSymbolBackendBridge
import com.scriptacus.riderunrealangelscript.lsp.AngelScriptLanguageServer
import com.scriptacus.riderunrealangelscript.protocol.NativeSymbolRequest
import com.scriptacus.riderunrealangelscript.protocol.NativeSymbolResponse
import com.scriptacus.riderunrealangelscript.util.GlobMatcher
import com.redhat.devtools.lsp4ij.LanguageServerManager
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import java.net.URI
import java.nio.file.Paths
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

internal data class NavigationSnapshot(
    val uri: String,
    val offset: Int,
    val line: Int,
    val character: Int,
    val word: String,
    val documentVersion: Long,
    val projectVersion: Long,
    val ignorePatterns: List<String>,
    val useUnreal: Boolean
)

internal data class NavigationDestination(
    val path: String,
    val offset: Int = -1,
    val endOffset: Int = -1,
    val line: Int = -1,
    val character: Int = -1,
    val endLine: Int = -1,
    val endCharacter: Int = -1,
    val displayName: String,
    val qualifiedName: String = "",
    val kind: String = "",
    val signature: String = ""
)

internal fun NavigationDestination.isSourceDeclaration(snapshot: NavigationSnapshot): Boolean {
    val targetUri = if (path.startsWith("file:")) URI(path) else Paths.get(path).toUri()
    val sourceUri = URI(snapshot.uri)
    val sameFile = if (com.intellij.openapi.util.SystemInfo.isWindows) {
        targetUri.normalize().path.equals(sourceUri.normalize().path, ignoreCase = true) &&
            targetUri.authority.orEmpty().equals(sourceUri.authority.orEmpty(), ignoreCase = true)
    } else targetUri.normalize() == sourceUri.normalize()
    if (!sameFile) return false
    return if (offset >= 0) offset == snapshot.offset
    else line == snapshot.line && character == snapshot.character
}

internal data class NavigationResolution(
    val status: String,
    val targets: List<NavigationDestination> = emptyList(),
    val message: String = ""
) {
    val transient: Boolean get() = status in setOf("notReady", "unavailable", "error", "timeout")

    fun isCacheFresh(ageNanos: Long): Boolean {
        if (transient || ageNanos < 0) return false
        // Backend index and Unreal type-database changes need not increment frontend PSI modification stamps.
        val lifetime = TimeUnit.SECONDS.toNanos(if (status == "notFound") 1 else 5)
        return ageNanos < lifetime
    }
}

internal data class NativeSymbolIdentity(
    val kind: String,
    val owner: String,
    val nativeName: String,
    val scriptName: String,
    val signature: String,
    val sourcePath: String
) {
    fun request(): NativeSymbolRequest =
        NativeSymbolRequest(kind, owner, nativeName, scriptName, signature, sourcePath, "declaration")
}

internal object NativeNavigationResponses {
    fun identities(response: Map<String, String>): List<NativeSymbolIdentity> {
        val candidates = response["candidates"]
        val maps = if (!candidates.isNullOrEmpty()) {
            JsonParser.parseString(candidates).asJsonArray.map { candidate ->
                candidate.asJsonObject.entrySet().associate { it.key to it.value.asString }
            }
        } else {
            listOf(response)
        }
        return maps.mapNotNull { values ->
            val className = values["className"].orEmpty()
            val symbolName = values["symbolName"].orEmpty()
            val nativeName = values["nativeName"].orEmpty().ifEmpty {
                symbolName.ifEmpty { className }
            }
            if (nativeName.isEmpty()) return@mapNotNull null
            val isType = className.isEmpty() || symbolName.isEmpty()
            NativeSymbolIdentity(
                values["kind"].orEmpty().ifEmpty { if (isType) "type" else "member" },
                values["owner"] ?: if (isType) "" else className,
                nativeName,
                values["scriptName"].orEmpty().ifEmpty { nativeName },
                values["signature"].orEmpty(),
                values["sourcePath"].orEmpty()
            )
        }.distinct()
    }

    fun combine(responses: List<NativeSymbolResponse>): NavigationResolution {
        val interrupted = responses.firstOrNull { it.status in setOf("notReady", "unavailable", "error") }
        if (interrupted != null) return NavigationResolution(interrupted.status, message = interrupted.message)
        val targets = responses.flatMap { it.targets.toList() }.map { target ->
            NavigationDestination(
                path = target.path,
                offset = target.offset,
                endOffset = target.endOffset,
                displayName = target.displayName,
                qualifiedName = target.qualifiedName,
                kind = target.kind,
                signature = target.signature
            )
        }.distinctBy { listOf(it.path, it.offset, it.endOffset, it.qualifiedName, it.signature) }
        return NavigationResolution(
            when (targets.size) { 0 -> "notFound"; 1 -> "resolved"; else -> "ambiguous" },
            targets,
            responses.firstOrNull { it.message.isNotEmpty() }?.message.orEmpty()
        )
    }
}

@Service(Service.Level.PROJECT)
internal class AngelScriptNavigationResolver(private val project: Project) : Disposable {
    private class Request(val snapshot: NavigationSnapshot) {
        val future = CompletableFuture<NavigationResolution>()
        private val calls = CopyOnWriteArrayList<CompletableFuture<*>>()
        @Volatile var completedAtNanos: Long? = null
            private set

        init {
            future.orTimeout(10, TimeUnit.SECONDS).whenComplete { _, _ ->
                completedAtNanos = System.nanoTime()
                calls.filterNot { it.isDone }.forEach { it.cancel(true) }
            }
        }

        fun <T> track(call: CompletableFuture<T>): CompletableFuture<T> {
            calls.add(call)
            if (future.isDone) call.cancel(true)
            return call
        }

        fun cancel() {
            future.cancel(true)
            calls.forEach { it.cancel(true) }
        }
    }

    private val requests = ConcurrentHashMap<String, Request>()

    fun resolve(snapshot: NavigationSnapshot): CompletableFuture<NavigationResolution> {
        val request = requests.compute(snapshot.uri) { _, previous ->
            val completed = previous?.future?.let {
                if (it.isDone && !it.isCompletedExceptionally && !it.isCancelled) it.getNow(null) else null
            }
            val fresh = completed == null || previous?.completedAtNanos?.let {
                completed.isCacheFresh(System.nanoTime() - it)
            } == true
            if (previous != null && previous.snapshot == snapshot && !previous.future.isCancelled &&
                !previous.future.isCompletedExceptionally && fresh) {
                previous
            } else {
                previous?.cancel()
                Request(snapshot).also { start(it) }
            }
        }!!
        return request.future
    }

    fun cancel(snapshot: NavigationSnapshot) {
        val request = requests[snapshot.uri]
        if (request?.snapshot == snapshot && requests.remove(snapshot.uri, request)) request.cancel()
    }

    private fun start(request: Request) {
        val snapshot = request.snapshot
        val operation = LanguageServerManager.getInstance(project).getLanguageServer("angelscript-lsp")
            .thenCompose { serverItem ->
                if (request.future.isDone || project.isDisposed) throw CancellationException()
                val server = serverItem?.server as? AngelScriptLanguageServer
                if (server == null) {
                    CompletableFuture.completedFuture(NavigationResolution("notReady", message = "AngelScript language server is not ready."))
                } else {
                    val params = DefinitionParams(TextDocumentIdentifier(snapshot.uri), Position(snapshot.line, snapshot.character))
                    request.track(server.textDocumentService.definition(params)).thenCompose { definition ->
                        if (request.future.isDone || project.isDisposed) throw CancellationException()
                        val scriptTargets = if (definition == null) emptyList() else if (definition.isLeft) {
                            definition.left.map { location ->
                                val range = location.range
                                NavigationDestination(
                                    path = location.uri, line = range.start.line, character = range.start.character,
                                    endLine = range.end.line, endCharacter = range.end.character, displayName = snapshot.word
                                )
                            }
                        } else {
                            definition.right.map { location ->
                                val range = location.targetSelectionRange
                                NavigationDestination(
                                    path = location.targetUri, line = range.start.line, character = range.start.character,
                                    endLine = range.end.line, endCharacter = range.end.character, displayName = snapshot.word
                                )
                            }
                        }
                        if (scriptTargets.isNotEmpty()) {
                            val allowed = scriptTargets.filterNot { isExcluded(it.path, snapshot.ignorePatterns) }
                            CompletableFuture.completedFuture(
                                NavigationResolution(when {
                                    allowed.isEmpty() -> "excluded"
                                    allowed.any { it.isSourceDeclaration(snapshot) } -> "usages"
                                    else -> "resolved"
                                }, allowed)
                            )
                        } else {
                            resolveNative(request, server)
                        }
                    }
                }
            }.whenComplete { result, error ->
                if (error == null) request.future.complete(result)
                else if (!request.future.isCancelled) {
                    request.future.complete(NavigationResolution("error", message = error.cause?.message ?: error.message.orEmpty()))
                }
            }
        request.track(operation)
    }

    private fun resolveNative(request: Request, server: AngelScriptLanguageServer): CompletableFuture<NavigationResolution> {
        val snapshot = request.snapshot
        val params = mapOf(
            "uri" to snapshot.uri,
            "position" to mapOf("line" to snapshot.line, "character" to snapshot.character)
        )
        return request.track(server.getCppSymbol(params)).thenCompose { nativeSymbol ->
            if (request.future.isDone || project.isDisposed) throw CancellationException()
            val identities = nativeSymbol?.let { NativeNavigationResponses.identities(it) }.orEmpty()
            if (identities.isEmpty()) {
                CompletableFuture.completedFuture(NavigationResolution("notFound"))
            } else if (snapshot.useUnreal) {
                CompletableFuture.completedFuture(NavigationResolution("unreal"))
            } else {
                val nativeRequests = identities.map { identity ->
                    request.track(NativeSymbolBackendBridge.resolve(project, identity.request()))
                }
                CompletableFuture.allOf(*nativeRequests.toTypedArray()).thenApply {
                    val resolution = NativeNavigationResponses.combine(nativeRequests.map { it.join() })
                    val allowed = resolution.targets.filterNot { isExcluded(it.path, snapshot.ignorePatterns) }
                    if (resolution.targets.isNotEmpty() && allowed.isEmpty()) NavigationResolution("excluded")
                    else resolution.copy(targets = allowed)
                }
            }
        }
    }

    fun navigateWithUnreal(snapshot: NavigationSnapshot): CompletableFuture<Boolean> {
        return LanguageServerManager.getInstance(project).getLanguageServer("angelscript-lsp").thenCompose { serverItem ->
            val server = serverItem?.server as? AngelScriptLanguageServer
            server?.navigateToCpp(mapOf(
                "uri" to snapshot.uri,
                "position" to mapOf("line" to snapshot.line, "character" to snapshot.character)
            )) ?: CompletableFuture.completedFuture(false)
        }
    }

    private fun isExcluded(path: String, patterns: List<String>): Boolean {
        val localPath = if (path.startsWith("file:")) Paths.get(URI(path)).toString() else path
        return GlobMatcher.matchesAny(localPath, patterns)
    }

    override fun dispose() {
        requests.values.forEach { it.cancel() }
        requests.clear()
    }

    companion object {
        fun getInstance(project: Project): AngelScriptNavigationResolver =
            project.getService(AngelScriptNavigationResolver::class.java)
    }
}
