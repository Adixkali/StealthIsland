package com.stealthisland.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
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
    /** Symmetric outward side tension used only during pill/card expansion. */
    val sideBulge: Float = 0f,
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
 * required; the silhouette is drawn as a small number of cubic paths in one Compose Canvas.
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
        liquidBulgeMax: Float = 0f,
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
        var sideBulge = 0f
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
            // Keep the compact capsule's top edge and horizontal center fixed while it flows
            // outward and downward into the expanded card.
            val e = expansion.coerceIn(0f, 1f)
            val top = bodyCenterY - bodyHeight / 2f
            val targetHeight = expandedH.coerceAtLeast(bodyHeight)
            bodyWidth = lerp(bodyWidth, expandedW.coerceAtLeast(bodyWidth), e)
            bodyHeight = lerp(bodyHeight, targetHeight, e)
            bodyCenterY = top + bodyHeight / 2f
            bodyCorner = lerp(bodyCorner, expandedCorner.coerceAtLeast(0f), e)

            // One shared scalar drives both sides of the outline, guaranteeing mirrored
            // curvature. The quintic-like pulse has zero slope at both endpoints, so the
            // liquid tension eases in/out instead of creating a tiny velocity kink at start/end.
            val bulgeEnvelope = 16f * e * e * (1f - e) * (1f - e)
            sideBulge = liquidBulgeMax.coerceAtLeast(0f) * bulgeEnvelope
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
            sideBulge = sideBulge,
        )
    }

    fun smooth(value: Float): Float {
        val x = value.coerceIn(0f, 1f)
        return x * x * x * (x * (x * 6f - 15f) + 10f)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}

/**
 * Draw the liquid membrane. The body fill and keyline share one mirrored Bézier path, while
 * content is rendered separately and stays sharp throughout the transition.
 */
@Composable
internal fun NeckMorphSurface(
    modifier: Modifier,
    frame: NeckFrame,
    color: Color = Color.Black,
    borderColor: Color = Color.White.copy(alpha = 0.09f),
    ambientColor: Color = Color.Transparent,
) {
    // Reuse paths across animation frames. Creating fresh Path objects on every draw can
    // add avoidable allocation/GC pressure during the morph, especially on 120 Hz displays.
    val bodyPath = remember { Path() }
    val neckPath = remember { Path() }

    Canvas(modifier) {
        if (frame.anchorRadius > 0.3f) {
            drawCircle(color = color, radius = frame.anchorRadius, center = frame.anchorCenter)
        }

        if (frame.bodyWidth > 1f && frame.bodyHeight > 1f) {
            updateLiquidBodyPath(bodyPath, frame)
            drawPath(bodyPath, color)
            if (ambientColor.alpha > 0.001f) {
                val tintCenter = Offset(
                    frame.bodyCenter.x + frame.bodyWidth * 0.18f,
                    frame.bodyCenter.y - frame.bodyHeight * 0.22f
                )
                drawPath(
                    path = bodyPath,
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ambientColor.copy(alpha = 0.34f),
                            ambientColor.copy(alpha = 0.16f),
                            Color.Transparent
                        ),
                        center = tintCenter,
                        radius = max(frame.bodyWidth, frame.bodyHeight) * 0.88f
                    )
                )
            }
            drawPath(
                path = bodyPath,
                color = borderColor,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        frame.neck?.let { neck ->
            val dy = neck.bottomY - neck.topY
            val waist = neck.waistControl
            neckPath.reset()
            neckPath.apply {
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
            drawPath(neckPath, color)
            if (ambientColor.alpha > 0.001f) {
                drawPath(
                    path = neckPath,
                    brush = Brush.radialGradient(
                        colors = listOf(ambientColor.copy(alpha = 0.22f), Color.Transparent),
                        center = frame.bodyCenter,
                        radius = max(frame.bodyWidth, frame.bodyHeight).coerceAtLeast(1f)
                    )
                )
            }
        }
    }
}

/** Build a rounded rectangle with equal, mirrored Bézier side tension. */
private fun updateLiquidBodyPath(path: Path, frame: NeckFrame) {
    path.reset()
    val left = frame.bodyCenter.x - frame.bodyWidth / 2f
    val right = frame.bodyCenter.x + frame.bodyWidth / 2f
    val top = frame.bodyCenter.y - frame.bodyHeight / 2f
    val bottom = frame.bodyCenter.y + frame.bodyHeight / 2f
    val radius = frame.bodyCorner.coerceIn(0f, min(frame.bodyWidth, frame.bodyHeight) / 2f)
    val sideRun = (frame.bodyHeight - 2f * radius).coerceAtLeast(0f)
    val sideEnvelope = (sideRun / (frame.bodyHeight * 0.42f).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val bulge = frame.sideBulge * sideEnvelope
    val cornerK = 0.55228475f

    path.apply {
        moveTo(left + radius, top)
        lineTo(right - radius, top)
        cubicTo(
            right - radius + radius * cornerK, top,
            right, top + radius - radius * cornerK,
            right, top + radius,
        )
        cubicTo(
            right + bulge, top + radius + sideRun * 0.30f,
            right + bulge, bottom - radius - sideRun * 0.30f,
            right, bottom - radius,
        )
        cubicTo(
            right, bottom - radius + radius * cornerK,
            right - radius + radius * cornerK, bottom,
            right - radius, bottom,
        )
        lineTo(left + radius, bottom)
        cubicTo(
            left + radius - radius * cornerK, bottom,
            left, bottom - radius + radius * cornerK,
            left, bottom - radius,
        )
        cubicTo(
            left - bulge, bottom - radius - sideRun * 0.30f,
            left - bulge, top + radius + sideRun * 0.30f,
            left, top + radius,
        )
        cubicTo(
            left, top + radius - radius * cornerK,
            left + radius - radius * cornerK, top,
            left + radius, top,
        )
        close()
    }
}
