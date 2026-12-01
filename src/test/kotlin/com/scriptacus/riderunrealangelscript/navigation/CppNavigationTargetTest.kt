package com.scriptacus.riderunrealangelscript.navigation

import com.intellij.pom.Navigatable
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.impl.FakePsiElement
import org.junit.Assert.*
import org.junit.Test

class CppNavigationTargetTest {
    @Test
    fun hoverQueriesDoNotNavigateAndExplicitNavigationRunsOnce() {
        val focusRequests = mutableListOf<Boolean>()
        val source = object : FakePsiElement() {
            override fun getParent(): PsiElement? = null
            override fun isValid(): Boolean = true
        }
        val target = createTarget(source) { focusRequests.add(it) }
        val navigatable = target as Navigatable

        repeat(3) {
            assertTrue(target.isValid)
            assertTrue(navigatable.canNavigate())
            assertTrue(navigatable.canNavigateToSource())
            assertEquals("HealthComponent", (target as PsiNamedElement).name)
            assertEquals(48, target.textOffset)
            assertSame(target, target.navigationElement)
        }
        assertTrue("Ctrl-hover target inspection must not open an editor", focusRequests.isEmpty())

        navigatable.navigate(true)
        assertEquals(listOf(true), focusRequests)
        navigatable.navigate(false)
        assertEquals(listOf(true, false), focusRequests)
    }

    @Test
    fun invalidTargetsDoNotNavigate() {
        var sourceValid = true
        var navigationCount = 0
        val source = object : FakePsiElement() {
            override fun getParent(): PsiElement? = null
            override fun isValid(): Boolean = sourceValid
        }
        val target = createTarget(source) { navigationCount++ } as Navigatable
        sourceValid = false

        assertFalse(target.canNavigate())
        assertFalse(target.canNavigateToSource())
        target.navigate(true)
        assertEquals(0, navigationCount)
    }

    @Test
    fun nativePresentationAndDeclarationRangeRemainSideEffectFree() {
        var navigationCount = 0
        val source = object : FakePsiElement() {
            override fun getParent(): PsiElement? = null
            override fun isValid(): Boolean = true
        }
        val target = createTarget(source) { navigationCount++ }
        val destination = NavigationDestination(
            path = "C:/Source/ExampleCharacter.h", offset = 48, endOffset = 63,
            displayName = "HealthComponent", qualifiedName = "AExampleCharacter::HealthComponent",
            kind = "variable"
        )
        val presentationMethod = target.javaClass.getDeclaredMethod(
            "withPresentation", NavigationDestination::class.java, Int::class.javaPrimitiveType
        )
        presentationMethod.isAccessible = true
        assertSame(target, presentationMethod.invoke(target, destination, 63))

        repeat(3) {
            assertEquals(TextRange(48, 63), target.textRange)
            assertEquals("AExampleCharacter::HealthComponent", (target as FakePsiElement).locationString)
            assertSame(source, target.parent)
            assertSame(target, target.navigationElement)
        }
        assertEquals(0, navigationCount)
        (target as Navigatable).navigate(true)
        assertEquals(1, navigationCount)
    }

    private fun createTarget(source: PsiElement, action: (Boolean) -> Unit): PsiElement {
        val targetClass = Class.forName(
            "com.scriptacus.riderunrealangelscript.navigation.AngelScriptCppNavigationHandler\$CppNavigationTarget"
        )
        val constructor = targetClass.declaredConstructors.single()
        constructor.isAccessible = true
        return constructor.newInstance(source, "HealthComponent", 48, action) as PsiElement
    }
}
