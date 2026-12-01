package com.scriptacus.riderunrealangelscript.lsp

import com.intellij.openapi.project.Project
import com.redhat.devtools.lsp4ij.ServerStatus
import com.redhat.devtools.lsp4ij.client.LanguageClientImpl
import com.scriptacus.riderunrealangelscript.settings.AngelScriptLspSettingsSync

/**
 * Custom language client for AngelScript.
 */
class AngelScriptLanguageClient(project: Project) : LanguageClientImpl(project) {

    override fun createSettings(): Any {
        return AngelScriptLspSettingsSync.buildConfiguration()
    }

    override fun handleServerStatusChanged(serverStatus: ServerStatus) {
        super.handleServerStatusChanged(serverStatus)

        // A restarted language server is a new process and has forgotten the Unreal port.
        // Re-send workspace/didChangeConfiguration whenever LSP4IJ reports it as started.
        if (serverStatus == ServerStatus.started) {
            triggerChangeConfiguration()
        }
    }
}
