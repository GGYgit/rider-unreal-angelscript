package com.scriptacus.riderunrealangelscript.navigation

import com.scriptacus.riderunrealangelscript.protocol.NativeSymbolResponse
import com.scriptacus.riderunrealangelscript.protocol.NativeSymbolTarget
import org.junit.Assert.*
import org.junit.Test

class NativeNavigationResponsesTest {
    @Test
    fun preservesNativeOwnerAndExportedNameSeparately() {
        val symbol = NativeNavigationResponses.identities(mapOf(
            "kind" to "function", "owner" to "AActor", "nativeName" to "K2_SetActorLocation",
            "scriptName" to "SetActorLocation", "signature" to "bool(FVector,bool)", "sourcePath" to "Actor.h"
        )).single()
        assertEquals("AActor", symbol.owner)
        assertEquals("K2_SetActorLocation", symbol.nativeName)
        assertEquals("SetActorLocation", symbol.scriptName)
        assertEquals("bool(FVector,bool)", symbol.signature)
        assertEquals("Actor.h", symbol.sourcePath)
    }

    @Test
    fun handlesTypeWithoutInventingAnOwner() {
        val symbol = NativeNavigationResponses.identities(mapOf(
            "kind" to "struct", "owner" to "", "nativeName" to "FExampleNativeCameraControlRequest"
        )).single()
        assertEquals("struct", symbol.kind)
        assertEquals("", symbol.owner)
        assertEquals("FExampleNativeCameraControlRequest", symbol.nativeName)
    }

    @Test
    fun preservesNamespaceIdentityWhenCreatingTheBackendRequest() {
        val request = NativeNavigationResponses.identities(mapOf(
            "kind" to "namespace", "owner" to "Gameplay::Geometry", "nativeName" to "Gameplay::Geometry",
            "scriptName" to "Geometry"
        )).single().request()
        assertEquals("namespace", request.kind)
        assertEquals("Gameplay::Geometry", request.owner)
        assertEquals("Gameplay::Geometry", request.nativeName)
        assertEquals("Geometry", request.scriptName)
        assertEquals("declaration", request.action)
    }

    @Test
    fun preservesNamespaceFunctionOwnerWithoutInventingALibraryClass() {
        val request = NativeNavigationResponses.identities(mapOf(
            "kind" to "namespaceFunction", "owner" to "Gameplay::Geometry", "nativeName" to "NativeProjectPoint",
            "scriptName" to "ProjectPoint", "signature" to "FVector(FVector)", "sourcePath" to "GeometryBindings.h"
        )).single().request()
        assertEquals("namespaceFunction", request.kind)
        assertEquals("Gameplay::Geometry", request.owner)
        assertEquals("NativeProjectPoint", request.nativeName)
        assertEquals("ProjectPoint", request.scriptName)
        assertEquals("FVector(FVector)", request.signature)
        assertEquals("GeometryBindings.h", request.sourcePath)
    }

    @Test
    fun preservesNamespaceFunctionCandidatesAlongsideNativeClassMethods() {
        val candidates = """[
            {"kind":"namespaceFunction","owner":"Gameplay::Geometry","nativeName":"ProjectPoint","signature":"FVector(FVector)"},
            {"kind":"function","owner":"UGeometryLibrary","nativeName":"ProjectPoint","signature":"FVector(FVector,float)"}
        ]"""
        val requests = NativeNavigationResponses.identities(mapOf("candidates" to candidates)).map { it.request() }
        assertEquals(listOf("namespaceFunction", "function"), requests.map { it.kind })
        assertEquals(listOf("Gameplay::Geometry", "UGeometryLibrary"), requests.map { it.owner })
        assertEquals(2, requests.size)
    }

    @Test
    fun retainsBackendNamespacePresentationAndLocation() {
        val namespace = NativeSymbolTarget(
            "C:/Source/GeometryBindings.h", 40, 48, "Geometry", "Gameplay::Geometry", "namespace", ""
        )
        val result = NativeNavigationResponses.combine(listOf(NativeSymbolResponse("resolved", "", arrayOf(namespace))))
        val target = result.targets.single()
        assertEquals("resolved", result.status)
        assertEquals("namespace", target.kind)
        assertEquals("Gameplay::Geometry", target.qualifiedName)
        assertEquals("C:/Source/GeometryBindings.h", target.path)
        assertEquals(40, target.offset)
        assertEquals(48, target.endOffset)
    }

    @Test
    fun retainsLegacyClassAndMemberResponseCompatibility() {
        val type = NativeNavigationResponses.identities(mapOf("className" to "", "symbolName" to "EDeathState")).single()
        assertEquals("type", type.kind)
        assertEquals("EDeathState", type.nativeName)
        assertEquals("", type.owner)
        val member = NativeNavigationResponses.identities(mapOf("className" to "AExampleCharacter", "symbolName" to "HealthComponent")).single()
        assertEquals("AExampleCharacter", member.owner)
        assertEquals("HealthComponent", member.nativeName)
    }

    @Test
    fun queriesDistinctOverloadCandidatesWithoutSelectingTheFirst() {
        val candidates = """[
            {"kind":"function","owner":"AActor","nativeName":"Move","signature":"void(float)"},
            {"kind":"function","owner":"AActor","nativeName":"Move","signature":"void(FVector)"},
            {"kind":"function","owner":"AActor","nativeName":"Move","signature":"void(float)"}
        ]"""
        val symbols = NativeNavigationResponses.identities(mapOf("candidates" to candidates))
        assertEquals(2, symbols.size)
        assertEquals(setOf("void(float)", "void(FVector)"), symbols.map { it.signature }.toSet())
    }

    @Test
    fun ignoresEmptyNativeIdentities() {
        assertTrue(NativeNavigationResponses.identities(emptyMap()).isEmpty())
    }

    @Test
    fun combinesAllOverloadLocationsAndDeduplicatesTheSameDeclaration() {
        val first = target(10, "Move(float)")
        val second = target(70, "Move(FVector)")
        val result = NativeNavigationResponses.combine(listOf(
            NativeSymbolResponse("resolved", "", arrayOf(first)),
            NativeSymbolResponse("ambiguous", "", arrayOf(first, second))
        ))
        assertEquals("ambiguous", result.status)
        assertEquals(listOf(10, 70), result.targets.map { it.offset })
    }

    @Test
    fun doesNotTurnNativeNotFoundIntoAnUnrelatedTextMatch() {
        val result = NativeNavigationResponses.combine(listOf(NativeSymbolResponse("notFound", "", emptyArray())))
        assertEquals("notFound", result.status)
        assertTrue(result.targets.isEmpty())
    }

    @Test
    fun doesNotAutoChooseAResolvedOverloadWhenAnotherRequestIsStillIndexing() {
        val result = NativeNavigationResponses.combine(listOf(
            NativeSymbolResponse("resolved", "", arrayOf(target(10, "Move(float)"))),
            NativeSymbolResponse("notReady", "Indexing", emptyArray())
        ))
        assertEquals("notReady", result.status)
        assertEquals("Indexing", result.message)
        assertTrue(result.targets.isEmpty())
    }

    @Test
    fun distinguishesBackendUnavailableFromMissingSymbol() {
        val result = NativeNavigationResponses.combine(listOf(NativeSymbolResponse("unavailable", "Backend not loaded", emptyArray())))
        assertEquals("unavailable", result.status)
        assertTrue(result.transient)
        assertFalse(NavigationResolution("notFound").transient)
    }

    private fun target(offset: Int, signature: String): NativeSymbolTarget =
        NativeSymbolTarget("C:/Source/Actor.h", offset, offset + 4, "Move", "AActor::Move", "function", signature)
}
