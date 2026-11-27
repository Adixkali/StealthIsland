package com.stealthisland.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One frame of the camera -> hanging drop -> liquid neck -> capsule morph. Values are px. */
internal data class NeckFrame(
    val anchorCenter: Offset,
    val anchorRadius: Float,
    val bodyCenter: Offset,
    val bodyWidth: Float,
    val bodyHeight: Float,
    val bodyCorner: Float,
    val neck: NeckSpan?,
)

/** Cubic connector joining the camera seed to the hanging body. Values are px. */
internal data class NeckSpan(
    val halfWidthAtAnchor: Float,
    val halfWidthAtBody: Float,
    val waistControl: Float,
    val topY: Float,
    val bottomY: Float,
)

/**
 * Pure geometry for the camera-originating liquid transition.
 *
 * Timeline (progress 0..1):
 *  0.00..0.15  camera seed appears
 *  0.10..0.48  a droplet descends and stretches a narrow curved neck
 *  0.48..0.80  the droplet rises, the neck thickens, and the drop is absorbed
 *  0.62..1.00  the fused shape stretches horizontally into the compact capsule
 *
 * The same geometry is used in reverse for exit. No blur, RuntimeShader, or offscreen layer is
 * required; the silhouette is three opaque fills in one Compose Canvas.
 */
internal object NeckGeometry {
    fun frame(
        progress: Float,
        expansion: Float,
        cx: Float,
        cy: Float,
        holeRadius: Float,
        compactW: Float,
        compactH: Float,
        expandedW: Float,
        expandedH: Float,
        expandedCorner: Float,
        dropDistance: Float,
    ): NeckFrame {
        val p = progress.coerceIn(0f, 1f)
        val seedT = smooth(p / 0.15f)
        val anchorRadius = holeRadius.coerceAtLeast(0f) * 1.06f * seedT

        val dropT = smooth((p - 0.10f) / 0.38f)
        val riseT = smooth((p - 0.48f) / 0.32f)
        val widthT = smooth((p - 0.62f) / 0.38f)
        val heightT = smooth((p - 0.58f) / 0.42f)

        val dropHeight = compactH.coerceAtLeast(0f) * 0.76f * dropT
        val dropWidth = dropHeight * (1f - 0.12f * sin(PI.toFloat() * dropT))
        val compactWidth = compactW.coerceAtLeast(0f)
        val compactHeight = compactH.coerceAtLeast(0f)

        var bodyWidth = lerp(dropWidth, compactWidth, widthT)
        var bodyHeight = lerp(dropHeight, compactHeight, heightT)
        var bodyCenterY = cy + dropDistance.coerceAtLeast(0f) * dropT * (1f - riseT)
        var bodyCorner = min(bodyWidth, bodyHeight) / 2f

        // A restrained horizontal overshoot at the final keyframe, released by the last frame.
        val overshoot = (progress - 1f).coerceIn(0f, 0.04f)
        if (overshoot > 0f) {
            bodyWidth *= 1f + overshoot * 0.22f
            bodyHeight *= 1f - overshoot * 0.07f
            bodyCorner = min(bodyWidth, bodyHeight) / 2f
        }

        var neck: NeckSpan? = null
        val bodyRadius = min(bodyWidth, bodyHeight) / 2f
        if (bodyRadius > 1f && expansion <= 0.001f && dropT > 0.015f && riseT < 0.98f) {
            val bodyTop = bodyCenterY - bodyHeight / 2f
            val anchorHalf = anchorRadius * 0.72f
            val anchorY = cy + sqrt(
                (anchorRadius * anchorRadius - anchorHalf * anchorHalf).coerceAtLeast(0f)
            )
            val bodyHalf = min(bodyRadius * 0.78f, bodyWidth * 0.42f)
            val bodyY = bodyTop + min(bodyHeight * 0.46f, bodyRadius * 0.88f)
            val gap = bodyY - anchorY

            if (gap > 1.5f) {
                val narrowWaist = max(anchorRadius * 0.22f, 2.5f)
                val hangingWaist = lerp(anchorRadius * 0.62f, narrowWaist, dropT)
                val returningWaist = lerp(hangingWaist, bodyHalf * 0.92f, riseT)
                val waist = returningWaist.coerceIn(1f, max(anchorHalf, bodyHalf))
                neck = NeckSpan(anchorHalf, bodyHalf, waist, anchorY, bodyY)
            }
        }

        if (expansion > 0f) {
            // Keep the compact capsule's top edge fixed while the card grows downward.
            val e = expansion.coerceIn(0f, 1f)
            val top = bodyCenterY - bodyHeight / 2f
            val targetHeight = expandedH.coerceAtLeast(bodyHeight)
            bodyWidth = lerp(bodyWidth, expandedW.coerceAtLeast(bodyWidth), e)
            bodyHeight = lerp(bodyHeight, targetHeight, e)
            bodyCenterY = top + bodyHeight / 2f
            bodyCorner = lerp(bodyCorner, expandedCorner.coerceAtLeast(0f), e)
            neck = null
        }

        return NeckFrame(
            anchorCenter = Offset(cx, cy),
            anchorRadius = anchorRadius,
            bodyCenter = Offset(cx, bodyCenterY),
            bodyWidth = bodyWidth,
            bodyHeight = bodyHeight,
            bodyCorner = bodyCorner.coerceIn(0f, min(bodyWidth, bodyHeight) / 2f),
            neck = neck,
        )
    }

    fun smooth(value: Float): Float {
        val x = value.coerceIn(0f, 1f)
        return x * x * x * (x * (x * 6f - 15f) + 10f)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}

/** Draw the liquid membrane. The text/icon layer is deliberately rendered separately and stays sharp. */
@Composable
internal fun NeckMorphSurface(
    modifier: Modifier,
    frame: NeckFrame,
    color: Color = Color.Black,
) {
    Canvas(modifier) {
        if (frame.anchorRadius > 0.3f) {
            drawCircle(color = color, radius = frame.anchorRadius, center = frame.anchorCenter)
        }

        if (frame.bodyWidth > 1f && frame.bodyHeight > 1f) {
            drawRoundRect(
                color = color,
                topLeft = Offset(
                    frame.bodyCenter.x - frame.bodyWidth / 2f,
                    frame.bodyCenter.y - frame.bodyHeight / 2f,
                ),
                size = Size(frame.bodyWidth, frame.bodyHeight),
                cornerRadius = CornerRadius(frame.bodyCorner),
            )
        }

        frame.neck?.let { neck ->
            val dy = neck.bottomY - neck.topY
            val waist = neck.waistControl
            val path = Path().apply {
                moveTo(frame.anchorCenter.x - neck.halfWidthAtAnchor, neck.topY)
                cubicTo(
                    frame.anchorCenter.x - waist, neck.topY + dy * 0.34f,
                    frame.anchorCenter.x - waist, neck.topY + dy * 0.66f,
                    frame.anchorCenter.x - neck.halfWidthAtBody, neck.bottomY,
                )
                lineTo(frame.anchorCenter.x + neck.halfWidthAtBody, neck.bottomY)
                cubicTo(
                    frame.anchorCenter.x + waist, neck.topY + dy * 0.66f,
                    frame.anchorCenter.x + waist, neck.topY + dy * 0.34f,
                    frame.anchorCenter.x + neck.halfWidthAtAnchor, neck.topY,
                )
                close()
            }
            drawPath(path, color)
        }
    }
}
