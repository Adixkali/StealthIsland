package com.stealthisland.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeckGeometryTest {
    private fun frame(progress: Float, expansion: Float = 0f) = NeckGeometry.frame(
        progress = progress,
        expansion = expansion,
        cx = 180f,
        cy = 28f,
        holeRadius = 8f,
        compactW = 218f,
        compactH = 44f,
        expandedW = 324f,
        expandedH = 118f,
        expandedCorner = 30f,
        dropDistance = 38f,
    )

    @Test
    fun nothingIsDrawnAtZeroProgress() {
        val result = frame(0f)
        assertEquals(0f, result.anchorRadius, 0.001f)
        assertEquals(0f, result.bodyWidth, 0.001f)
        assertEquals(0f, result.bodyHeight, 0.001f)
        assertNull(result.neck)
    }

    @Test
    fun cameraSeedAppearsBeforeTheDroplet() {
        val seed = frame(0.14f)
        assertTrue(seed.anchorRadius > 7f)
        assertTrue(seed.bodyHeight < 5f)
        assertNull(seed.neck)
    }

    @Test
    fun dropletHangsBelowCameraWithAContinuousNeck() {
        val result = frame(0.40f)
        assertNotNull(result.neck)
        assertTrue(result.bodyCenter.y > result.anchorCenter.y + result.anchorRadius)
        assertTrue(result.neck!!.bottomY > result.neck!!.topY)
        assertTrue(result.neck!!.waistControl > 0f)
    }

    @Test
    fun dropletReturnsTowardCameraBeforeCapsuleFinishesForming() {
        val hanging = frame(0.44f)
        val returning = frame(0.76f)
        assertTrue(hanging.bodyCenter.y > returning.bodyCenter.y)
        assertNull(returning.neck)
        assertTrue(returning.bodyWidth < 218f)
    }

    @Test
    fun capsuleWidensProgressivelyInsteadOfJumpingAtTheEnd() {
        val p70 = frame(0.70f).bodyWidth
        val p80 = frame(0.80f).bodyWidth
        val p90 = frame(0.90f).bodyWidth
        val p98 = frame(0.98f).bodyWidth
        assertTrue(p70 < p80)
        assertTrue(p80 < p90)
        assertTrue(p90 < p98)
        assertTrue(p80 < 218f * 0.75f)
        assertTrue(p90 < 218f)
    }

    @Test
    fun settlesAtCompactCapsuleCenteredOnCamera() {
        val result = frame(1f)
        assertNull(result.neck)
        assertEquals(218f, result.bodyWidth, 0.5f)
        assertEquals(44f, result.bodyHeight, 0.5f)
        assertEquals(28f, result.bodyCenter.y, 0.5f)
        assertEquals(180f, result.bodyCenter.x, 0.5f)
    }

    @Test
    fun expandedCardGrowsDownwardWithoutMovingItsTopEdge() {
        val compact = frame(1f)
        val expanded = frame(1f, expansion = 1f)
        assertEquals(
            compact.bodyCenter.y - compact.bodyHeight / 2f,
            expanded.bodyCenter.y - expanded.bodyHeight / 2f,
            0.5f,
        )
        assertEquals(324f, expanded.bodyWidth, 0.5f)
        assertEquals(118f, expanded.bodyHeight, 0.5f)
    }

    @Test
    fun expansionNeverDrawsTheNeckConnector() {
        assertNull(frame(1f, expansion = 0.5f).neck)
    }
}
