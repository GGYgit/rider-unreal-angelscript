package com.scriptacus.riderunrealangelscript.lsp

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import com.redhat.devtools.lsp4ij.LanguageServerManager
import com.scriptacus.riderunrealangelscript.lang.AngelScriptLanguage
import com.scriptacus.riderunrealangelscript.settings.AngelScriptLspSettings
import com.scriptacus.riderunrealangelscript.settings.AngelScriptLspSettingsSync
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sends initial configuration to the LSP server when a project opens.
 * Implements retry logic with exponential backoff to handle slow LSP startup.
 */
class AngelScriptLspInitializer : ProjectActivity {
    private val LOG = Logger.getInstance(AngelScriptLspInitializer::class.java)

    companion object {
        private const val SERVER_ID = "angelscript-lsp"
    }

    override suspend fun execute(project: Project) {
        val settings = AngelScriptLspSettings.getInstance().state
        val initialDelay = settings.lspInitialDelayMs.toLong()
        val maxRetries = settings.lspMaxRetries
        val backoffBase = settings.lspRetryBackoffMs.toLong()

        LOG.info("Scheduling LSP initialization for project: ${project.name} (initial delay: ${initialDelay}ms, max retries: $maxRetries)")

        // Schedule the first attempt
        scheduleSettingsSync(project, initialDelay, maxRetries, backoffBase, AtomicInteger(0))
    }

    private fun scheduleSettingsSync(
        project: Project,
        delay: Long,
        maxRetries: Int,
        backoffBase: Long,
        attemptCounter: AtomicInteger
    ) {
        AppExecutorUtil.getAppScheduledExecutorService().schedule({
            val attempt = attemptCounter.incrementAndGet()
            LOG.info("Attempting to send configuration to AngelScript LSP server (attempt $attempt/${maxRetries + 1})")

            // Check if LSP server is ready
            val serverStatus = LanguageServerManager.getInstance(project)
                .getServerStatus(SERVER_ID)

            val isLspReady = serverStatus == com.redhat.devtools.lsp4ij.ServerStatus.started

            if (isLspReady || attempt > maxRetries) {
                if (isLspReady) {
                    LOG.info("LSP server is ready (status: $serverStatus), sending configuration")
                    startKeepAliveAndSync(project)
                } else {
                    LOG.warn("LSP server not ready after $attempt attempts (status: $serverStatus), starting it and sending configuration")
                    startKeepAliveAndSync(project)
                }
            } else {
                // Calculate exponential backoff: backoffBase * (2^(attempt-1))
                val nextDelay = backoffBase * (1 shl (attempt - 1))
                LOG.info("LSP server not ready yet (status: $serverStatus), retrying in ${nextDelay}ms (attempt ${attempt + 1}/${maxRetries + 1})")
                scheduleSettingsSync(project, nextDelay, maxRetries, backoffBase, attemptCounter)
            }
        }, delay, TimeUnit.MILLISECONDS)
    }

    /**
     * LSP4IJ normally stops a language server when it has no active editor.
     * The AngelScript server keeps its Unreal TCP connection and runtime type
     * database in process memory, so stopping it also loses the configuration
     * notification that selects the Unreal port. Keep one project-scoped lease
     * and send configuration after the server has completed initialization.
     */
    private fun startKeepAliveAndSync(project: Project) {
        LanguageServerManager.getInstance(project)
            .getLanguageServer(SERVER_ID)
            .thenAccept { serverItem ->
                if (serverItem == null) {
                    LOG.warn("AngelScript LSP server is unavailable")
                    return@thenAccept
                }

                val lease = serverItem.keepAlive()
                Disposer.register(project, lease)
                AngelScriptLspSettingsSync(project).syncSettingsToLsp(serverItem)
                LOG.info("AngelScript LSP configuration sent; server will remain active for this project")
            }
            .exceptionally { error ->
                LOG.error("Failed to start or configure AngelScript LSP server", error)
                null
            }
    }
}
