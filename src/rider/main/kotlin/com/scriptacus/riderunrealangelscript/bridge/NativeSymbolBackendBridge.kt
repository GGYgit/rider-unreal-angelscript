package com.scriptacus.riderunrealangelscript.bridge

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.jetbrains.rd.framework.util.asCompletableFuture
import com.jetbrains.rd.util.lifetime.LifetimeDefinition
import com.jetbrains.rider.projectView.hasSolution
import com.jetbrains.rider.projectView.solution
import com.scriptacus.riderunrealangelscript.protocol.NativeSymbolRequest
import com.scriptacus.riderunrealangelscript.protocol.NativeSymbolResponse
import com.scriptacus.riderunrealangelscript.protocol.angelScriptNativeNavigationModel
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Pure async query over Rider's solution protocol. UI navigation belongs to the native IDE action. */
object NativeSymbolBackendBridge {
    private const val REQUEST_TIMEOUT_SECONDS = 8L

    fun resolve(project: Project, request: NativeSymbolRequest): CompletableFuture<NativeSymbolResponse> {
        val result = CompletableFuture<NativeSymbolResponse>()
        // Creating a solution extension must happen on the protocol/UI scheduler. The call itself is async.
        ApplicationManager.getApplication().invokeLater {
            if (result.isDone) return@invokeLater
            if (project.isDisposed || !project.hasSolution) {
                result.complete(unavailable("Rider has no open backend solution."))
                return@invokeLater
            }

            try {
                val model = project.solution.angelScriptNativeNavigationModel
                val modelLifetime = model.bindLifetime
                if (modelLifetime == null) {
                    result.complete(NativeSymbolResponse("notReady", "Rider's solution protocol is not bound yet.", emptyArray()))
                    return@invokeLater
                }
                val requestLifetime = LifetimeDefinition(modelLifetime)
                result.whenComplete { _, _ -> requestLifetime.terminate() }
                requestLifetime.onTermination {
                    if (!result.isDone) result.cancel(false)
                }
                model.resolveNativeSymbol.start(requestLifetime.lifetime, request).asCompletableFuture()
                    .whenComplete { response, failure ->
                        if (failure == null) result.complete(response)
                        else if (!result.isDone) result.complete(unavailable(failure.message ?: "Backend request failed."))
                    }
            } catch (failure: Exception) {
                result.complete(unavailable(failure.message ?: "Rider's native symbol backend is unavailable."))
            }
        }

        // An older/missing backend plugin has no endpoint. Bound the wait and cancel its RD request.
        CompletableFuture.delayedExecutor(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).execute {
            result.complete(unavailable("Rider's native symbol backend did not answer in time."))
        }
        return result
    }

    private fun unavailable(message: String) = NativeSymbolResponse("unavailable", message, emptyArray())
}
