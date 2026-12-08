package com.scriptacus.riderunrealangelscript.navigation

import com.intellij.openapi.util.SystemInfo
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Paths

class DeclarationUsageRoutingTest {
    private val source = Paths.get("Script", "含空格 Scripts", "Player.as").toAbsolutePath()
    private val snapshot = NavigationSnapshot(source.toUri().toString(), 120, 5, 10, "MonsterEnterMoveName", 1, 1, emptyList(), false)
    private val declaration = NavigationDestination(source.toUri().toString(), line = 5, character = 10, displayName = snapshot.word)

    @Test
    fun declarationRoutesToUsagesButReferenceStillRoutesToDeclaration() {
        assertTrue(declaration.isSourceDeclaration(snapshot))
        assertFalse(declaration.isSourceDeclaration(snapshot.copy(offset = 400, line = 20, character = 10)))
        assertFalse(declaration.isSourceDeclaration(snapshot.copy(offset = 121, character = 11)))
    }

    @Test
    fun identicalPositionAndNameInAnotherFileIsNotADeclarationClick() {
        assertFalse(declaration.copy(path = source.resolveSibling("Other.as").toUri().toString()).isSourceDeclaration(snapshot))
    }

    @Test
    fun nativeFilePathsAndOffsetsUseTheSameIdentity() {
        assertTrue(declaration.copy(path = source.toString(), offset = 120).isSourceDeclaration(snapshot))
        assertFalse(declaration.copy(path = source.toString(), offset = 121).isSourceDeclaration(snapshot))
    }

    @Test
    fun encodedPathsAndWindowsDriveCaseDoNotBreakDeclarationDetection() {
        assertTrue(declaration.copy(path = source.toUri().toASCIIString()).isSourceDeclaration(snapshot))
        if (SystemInfo.isWindows) {
            assertTrue(declaration.copy(path = source.toUri().toString().lowercase()).isSourceDeclaration(snapshot))
        }
    }
}
