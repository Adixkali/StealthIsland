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
        expandedH = 150f,
        expandedCorner = 28f,
        dropDistance = 38f,
        liquidBulgeMax = 8f,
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
        assertEquals(150f, expanded.bodyHeight, 0.5f)
    }


    @Test
    fun liquidSideTensionIsSymmetricAndResolvesAtBothEnds() {
        val compact = frame(1f, expansion = 0f)
        val flowing = frame(1f, expansion = 0.5f)
        val expanded = frame(1f, expansion = 1f)

        assertEquals(0f, compact.sideBulge, 0.001f)
        assertTrue(flowing.sideBulge > 7.9f)
        assertEquals(0f, expanded.sideBulge, 0.001f)
        assertEquals(180f, compact.bodyCenter.x, 0.001f)
        assertEquals(180f, flowing.bodyCenter.x, 0.001f)
        assertEquals(180f, expanded.bodyCenter.x, 0.001f)
    }

    @Test
    fun expansionRetainsTheSameTopEdgeAndCenterAtIntermediateProgress() {
        val compact = frame(1f, expansion = 0f)
        listOf(0.2f, 0.4f, 0.6f, 0.8f).forEach { progress ->
            val intermediate = frame(1f, expansion = progress)
            assertEquals(compact.bodyCenter.y - compact.bodyHeight / 2f,
                intermediate.bodyCenter.y - intermediate.bodyHeight / 2f, 0.5f)
            assertEquals(180f, intermediate.bodyCenter.x, 0.001f)
        }
    }

    @Test
    fun expansionNeverDrawsTheNeckConnector() {
        assertNull(frame(1f, expansion = 0.5f).neck)
    }

    @Test
    fun liquidBulgeEasesInAndOutWithoutAnEndpointKink() {
        val nearStart = frame(1f, expansion = 0.01f).sideBulge
        val early = frame(1f, expansion = 0.10f).sideBulge
        val middle = frame(1f, expansion = 0.50f).sideBulge
        val late = frame(1f, expansion = 0.90f).sideBulge
        val nearEnd = frame(1f, expansion = 0.99f).sideBulge

        assertTrue(nearStart < 0.02f)
        assertTrue(early > nearStart)
        assertTrue(middle > early)
        assertEquals(early, late, 0.02f)
        assertTrue(nearEnd < 0.02f)
    }

    @Test
    fun signatureMorphGeometryDoesNotDependOnExpandedPanelDimensions() {
        listOf(0f, 0.14f, 0.40f, 0.76f, 1f).forEach { progress ->
            fun frame(expandedWidth: Float, expandedHeight: Float) = NeckGeometry.frame(
                progress = progress,
                expansion = 0f,
                cx = 180f,
                cy = 28f,
                holeRadius = 8f,
                compactW = 218f,
                compactH = 44f,
                expandedW = expandedWidth,
                expandedH = expandedHeight,
                expandedCorner = 28f,
                dropDistance = 38f,
                liquidBulgeMax = 8f,
            )
            assertEquals(frame(324f, 150f), frame(216f, 390f))
        }
    }

}
