package com.stealthisland.app.ui

/**
 * Small, deterministic policy for staging a WRAP_CONTENT overlay viewport around animations.
 * The viewport may grow before a transition, but it must not shrink until the animated shape
 * has settled at its smaller endpoint.
 */
internal data class IslandViewportSizeDp(val widthDp: Float, val heightDp: Float)

internal object IslandViewportPolicy {
    fun stageSize(current: IslandViewportSizeDp, target: IslandViewportSizeDp): IslandViewportSizeDp =
        IslandViewportSizeDp(
            widthDp = stageExtent(current.widthDp, target.widthDp),
            heightDp = stageExtent(current.heightDp, target.heightDp),
        )

    fun settleSize(target: IslandViewportSizeDp): IslandViewportSizeDp = target

    fun stageExtent(currentDp: Float, targetDp: Float): Float = maxOf(currentDp, targetDp)

    fun settleExtent(targetDp: Float): Float = targetDp

    fun compactCanvasHeightDp(
        anchorLocalYDp: Float,
        dropBottomDp: Float,
        bottomPaddingDp: Float,
    ): Float = anchorLocalYDp + dropBottomDp + bottomPaddingDp

    fun expandedCanvasHeightDp(
        anchorLocalYDp: Float,
        dropBottomDp: Float,
        viewportExpandedHeightDp: Float,
        compactHeightDp: Float,
        bottomPaddingDp: Float,
    ): Float = anchorLocalYDp +
        maxOf(dropBottomDp, viewportExpandedHeightDp - compactHeightDp / 2f) +
        bottomPaddingDp
}
