package com.stealthisland.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandViewportPolicyTest {
    @Test
    fun expandingStagesTheViewportAtTheLargerEndpoint() {
        assertEquals(358f, IslandViewportPolicy.stageExtent(324f, 358f), 0.001f)
    }

    @Test
    fun shrinkingKeepsTheLargerViewportUntilTheShapeSettles() {
        val staged = IslandViewportPolicy.stageExtent(358f, 324f)
        assertEquals(358f, staged, 0.001f)
        assertEquals(324f, IslandViewportPolicy.settleExtent(324f), 0.001f)
    }

    @Test
    fun expandedViewportContainsBothTheDropAndExpandedCard() {
        val compact = IslandViewportPolicy.compactCanvasHeightDp(
            anchorLocalYDp = 26f,
            dropBottomDp = 54.72f,
            bottomPaddingDp = 12f,
        )
        val expanded = IslandViewportPolicy.expandedCanvasHeightDp(
            anchorLocalYDp = 26f,
            dropBottomDp = 54.72f,
            viewportExpandedHeightDp = 688f,
            compactHeightDp = 44f,
            bottomPaddingDp = 12f,
        )
        assertTrue(expanded > compact)
        assertEquals(704f, expanded, 0.01f)
    }

    @Test
    fun compactViewportDoesNotReserveImmersivePlayerHeight() {
        val compact = IslandViewportPolicy.compactCanvasHeightDp(
            anchorLocalYDp = 26f,
            dropBottomDp = 54.72f,
            bottomPaddingDp = 12f,
        )
        assertEquals(92.72f, compact, 0.01f)
    }
    @Test
    fun availableWidthReservesTwentyDpOnBothSides() {
        assertEquals(320f, IslandViewportPolicy.availableWidthDp(360f), 0.001f)
        assertEquals(335f, IslandViewportPolicy.availableWidthDp(375f), 0.001f)
        assertEquals(372f, IslandViewportPolicy.availableWidthDp(412f), 0.001f)
    }

    @Test
    fun compactPillRemainsTwoHundredSixteenDpWhenMarginsFit() {
        val available = IslandViewportPolicy.availableWidthDp(360f)
        assertEquals(216f, minOf(216f, available), 0.001f)
    }

    @Test
    fun expandedCardRetainsThreeHundredTwentyFourDpCapWhereItFits() {
        val wideAvailable = IslandViewportPolicy.availableWidthDp(400f)
        val narrowAvailable = IslandViewportPolicy.availableWidthDp(360f)
        assertEquals(324f, minOf(324f, wideAvailable), 0.001f)
        assertEquals(320f, minOf(324f, narrowAvailable), 0.001f)
    }

    @Test
    fun narrowScreensNeverReturnMoreThanTheTwentyDpMarginAllows() {
        assertEquals(120f, IslandViewportPolicy.availableWidthDp(160f), 0.001f)
        assertEquals(0f, IslandViewportPolicy.availableWidthDp(32f), 0.001f)
    }

    @Test
    fun pairedViewportStagesBothDimensionsBeforeExpansion() {
        val staged = IslandViewportPolicy.stageSize(
            IslandViewportSizeDp(widthDp = 216f, heightDp = 92f),
            IslandViewportSizeDp(widthDp = 324f, heightDp = 390f),
        )
        assertEquals(324f, staged.widthDp, 0.001f)
        assertEquals(390f, staged.heightDp, 0.001f)
    }

    @Test
    fun pairedViewportRetainsLargerBoundsWhileShrinking() {
        val staged = IslandViewportPolicy.stageSize(
            IslandViewportSizeDp(widthDp = 324f, heightDp = 390f),
            IslandViewportSizeDp(widthDp = 216f, heightDp = 228f),
        )
        assertEquals(324f, staged.widthDp, 0.001f)
        assertEquals(390f, staged.heightDp, 0.001f)
        val settled = IslandViewportPolicy.settleSize(
            IslandViewportSizeDp(widthDp = 216f, heightDp = 228f)
        )
        assertEquals(216f, settled.widthDp, 0.001f)
        assertEquals(228f, settled.heightDp, 0.001f)
    }

    @Test
    fun pairedViewportSupportsOneDimensionGrowingAndTheOtherShrinking() {
        val staged = IslandViewportPolicy.stageSize(
            IslandViewportSizeDp(widthDp = 324f, heightDp = 228f),
            IslandViewportSizeDp(widthDp = 216f, heightDp = 390f),
        )
        assertEquals(324f, staged.widthDp, 0.001f)
        assertEquals(390f, staged.heightDp, 0.001f)
    }

}
