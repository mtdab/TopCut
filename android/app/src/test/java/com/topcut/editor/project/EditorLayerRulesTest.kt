package com.topcut.editor.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorLayerRulesTest {
    @Test
    fun acceptsIndependentAndNestedLayers() {
        assertTrue(EditorLayerRules.hasValidParentGraph(listOf(
            LayerIdentity("background", null),
            LayerIdentity("title", "background"),
            LayerIdentity("badge", "title")
        )))
    }

    @Test
    fun rejectsMissingParentsAndSelfParenting() {
        assertFalse(EditorLayerRules.hasValidParentGraph(listOf(
            LayerIdentity("title", "missing")
        )))
        assertFalse(EditorLayerRules.hasValidParentGraph(listOf(
            LayerIdentity("title", "title")
        )))
    }

    @Test
    fun rejectsParentCycles() {
        assertFalse(EditorLayerRules.hasValidParentGraph(listOf(
            LayerIdentity("a", "b"),
            LayerIdentity("b", "c"),
            LayerIdentity("c", "a")
        )))
    }

    @Test
    fun clampsTransformToSafeRanges() {
        val safe = LayerTransform(
            x = 50000f, y = -50000f, scaleX = 0f, scaleY = 20f,
            rotationX = 120f, rotationY = -120f, opacity = 4f
        ).normalized()
        assertEquals(10000f, safe.x)
        assertEquals(-10000f, safe.y)
        assertEquals(0.01f, safe.scaleX)
        assertEquals(10f, safe.scaleY)
        assertEquals(80f, safe.rotationX)
        assertEquals(-80f, safe.rotationY)
        assertEquals(1f, safe.opacity)
    }
}
