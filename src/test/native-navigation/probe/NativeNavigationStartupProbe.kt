package com.scriptacus.riderunrealangelscript.probe

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.StartupActivity
import com.intellij.util.concurrency.AppExecutorUtil
import com.scriptacus.riderunrealangelscript.bridge.NativeSymbolBackendBridge
import com.scriptacus.riderunrealangelscript.protocol.NativeSymbolRequest
import com.scriptacus.riderunrealangelscript.protocol.NativeSymbolResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** TEST ONLY: build as a separate JAR and register only in the isolated sandbox plugin.xml. */
class NativeNavigationStartupProbe : StartupActivity.DumbAware {
    override fun runActivity(project: Project) {
        val basePath = project.basePath ?: return
        val fixture = Path.of(basePath, "expected-navigation.json")
        if (!Files.isRegularFile(fixture)) return
        val cases = JsonParser.parseString(Files.readString(fixture)).asJsonArray.map { entry ->
            val item = entry.asJsonObject
            Case(item["name"].asString, NativeSymbolRequest(item["kind"].asString,
                item["owner"].asString, item["nativeName"].asString, "", item["signature"].asString,
                Path.of(basePath, "FixtureTypes.h").toString(), item["action"].asString),
                item["expectedStatus"].asString, item["expectedFile"].asString,
                item["expectedOffsets"].asJsonArray.map { it.asInt })
        }
        write(mapOf("phase" to "started", "project" to basePath, "total" to cases.size))
        attempt(project, cases, 1)
    }

    private fun attempt(project: Project, cases: List<Case>, attempt: Int) {
        if (project.isDisposed) return
        val futures = cases.map { test ->
            NativeSymbolBackendBridge.resolve(project, test.request).handle { response, error ->
                val value = response ?: NativeSymbolResponse("error", error?.toString() ?: "No response", emptyArray())
                val matches = value.status == test.status && value.targets.size == test.offsets.size &&
                    value.targets.map { it.offset }.sorted() == test.offsets.sorted() &&
                    value.targets.all { Path.of(it.path).fileName.toString() == test.file }
                mapOf("name" to test.name, "passed" to matches, "expectedStatus" to test.status,
                    "expectedFile" to test.file, "expectedOffsets" to test.offsets, "response" to value)
            }
        }
        CompletableFuture.allOf(*futures.toTypedArray()).whenComplete { _, error ->
            val results = futures.map { it.join() }
            val passed = results.count { it["passed"] == true }
            val complete = passed == cases.size || attempt >= 30
            write(mapOf("phase" to if (complete) "complete" else "indexing", "attempt" to attempt,
                "passed" to passed, "total" to cases.size, "error" to error?.toString(), "cases" to results))
            if (!complete && !project.isDisposed) {
                AppExecutorUtil.getAppScheduledExecutorService().schedule(
                    { attempt(project, cases, attempt + 1) }, 5, TimeUnit.SECONDS)
            }
        }
    }

    private fun write(value: Any) {
        val destination = Path.of(PathManager.getSystemPath(), "native-navigation-probe.json")
        Files.createDirectories(destination.parent)
        Files.writeString(destination, GsonBuilder().setPrettyPrinting().create().toJson(value))
    }

    private data class Case(val name: String, val request: NativeSymbolRequest, val status: String,
                            val file: String, val offsets: List<Int>)
}
