package com.scriptacus.riderunrealangelscript.navigation

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class NavigationCachePolicyTest {
    @Test
    fun resolvedTargetsExpireAfterFiveSecondsWithoutAnEditorChange() {
        for (status in listOf("resolved", "ambiguous")) {
            val result = NavigationResolution(status)
            assertTrue(result.isCacheFresh(seconds(5) - 1))
            assertFalse(result.isCacheFresh(seconds(5)))
        }
    }

    @Test
    fun missingSymbolsRetryAfterOneSecondForNewBackendIndexEntries() {
        val result = NavigationResolution("notFound")
        assertTrue(result.isCacheFresh(seconds(1) - 1))
        assertFalse(result.isCacheFresh(seconds(1)))
    }

    @Test
    fun backendFailuresAndReadinessChangesRetryImmediately() {
        for (status in listOf("notReady", "unavailable", "error", "timeout")) {
            assertFalse(NavigationResolution(status).isCacheFresh(0))
        }
    }

    @Test
    fun otherCompletedResultsAlsoHaveBoundedFreshness() {
        for (status in listOf("excluded", "unreal")) {
            val result = NavigationResolution(status)
            assertTrue(result.isCacheFresh(0))
            assertFalse(result.isCacheFresh(seconds(5)))
            assertFalse(result.isCacheFresh(-1))
        }
    }

    private fun seconds(value: Long): Long = TimeUnit.SECONDS.toNanos(value)
}
