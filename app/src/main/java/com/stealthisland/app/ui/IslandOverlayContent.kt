package com.stealthisland.app.ui

import android.app.PendingIntent
import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Image
import com.stealthisland.app.core.IslandEvent
import com.stealthisland.app.core.IslandEventBus
import com.stealthisland.app.core.IslandEventKind
import com.stealthisland.app.core.MediaBridge
import com.stealthisland.app.core.MediaSnapshot
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.min

private const val TAG = "StealthIsland"
private const val ENTRANCE_DURATION_MS = 1_200

private enum class PresentationKind {
    EVENT,
    MEDIA
}

private sealed interface IslandPresentation {
    val kind: PresentationKind

    data class Event(val event: IslandEvent) : IslandPresentation {
        override val kind = PresentationKind.EVENT
    }

    data class Media(val media: MediaSnapshot) : IslandPresentation {
        override val kind = PresentationKind.MEDIA
    }
}

@Composable
fun IslandOverlayContent() {
    val event = IslandEventBus.currentEvent
    val media = IslandEventBus.media
    val active = IslandEventBus.serviceActive && IslandEventBus.displayOn
    val currentPresentation = when {
        !active -> null
        event != null -> IslandPresentation.Event(event)
        media != null -> IslandPresentation.Media(media)
        else -> null
    }
    val hasPresentation = currentPresentation != null

    var expanded by remember { mutableStateOf(false) }
    var expandedContainer by remember { mutableStateOf(false) }
    var displayedPresentation by remember { mutableStateOf<IslandPresentation?>(null) }
    var exiting by remember { mutableStateOf(false) }
    var exitStartProgress by remember { mutableFloatStateOf(0f) }

    // One progress value drives the complete camera -> drop -> capsule path and its reverse.
    val morph = remember { Animatable(0f) }
    val expansion = remember { Animatable(0f) }
    val contentOpacity = remember { Animatable(0f) }

    SideEffect {
        if (currentPresentation != null && displayedPresentation != currentPresentation) {
            displayedPresentation = currentPresentation
        }
    }

    LaunchedEffect(hasPresentation) {
        if (hasPresentation) {
            exiting = false
            expanded = false
            expandedContainer = false
            if (morph.value <= 0.001f) {
                morph.snapTo(0f)
                expansion.snapTo(0f)
                contentOpacity.snapTo(0f)
            }

            coroutineScope {
                val shapeJob = launch {
                    morph.animateTo(
                        targetValue = 1f,
                        animationSpec = keyframes {
                            durationMillis = ENTRANCE_DURATION_MS
                            0f at 0 using LinearEasing
                            0.15f at 180 using LinearEasing
                            0.48f at 610 using LinearEasing
                            0.80f at 960 using LinearEasing
                            1.035f at 1_080 using LinearEasing
                            1f at ENTRANCE_DURATION_MS using FastOutSlowInEasing
                        }
                    )
                }
                val contentJob = launch {
                    contentOpacity.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = 220,
                            delayMillis = 900,
                            easing = FastOutSlowInEasing
                        )
                    )
                }
                shapeJob.join()
                contentJob.join()
            }
        } else {
            if (morph.value > 0.001f) {
                exiting = true
                exitStartProgress = morph.value

                // Dismiss text and icons before the silhouette starts its reverse morph.
                contentOpacity.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 90, easing = FastOutSlowInEasing)
                )

                // Fold an expanded card back to its compact capsule before retracting it.
                if (expansion.value > 0.001f) {
                    expansion.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                    )
                }

                morph.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 760, easing = LinearEasing)
                )
            }
            displayedPresentation = null
            expanded = false
            expandedContainer = false
            exiting = false
            exitStartProgress = 0f
            contentOpacity.snapTo(0f)
            expansion.snapTo(0f)
        }
    }

    LaunchedEffect(expanded, hasPresentation) {
        if (hasPresentation && !exiting) {
            if (expanded) {
                // Resize the touch/drawing window first. Wait for Compose and WindowManager to
                // apply the new width before animating the card geometry.
                expandedContainer = true
                withFrameNanos { }
                withFrameNanos { }
                expansion.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = 520f,
                        visibilityThreshold = 0.001f
                    )
                )
            } else {
                expansion.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.84f,
                        stiffness = 560f,
                        visibilityThreshold = 0.001f
                    )
                )
                // Shrink the window only after the shape has returned to compact dimensions.
                withFrameNanos { }
                withFrameNanos { }
                expandedContainer = false
            }
        }
    }

    val mode = displayedPresentation?.kind
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val availableWidth = (configuration.screenWidthDp.dp - 28.dp).coerceAtLeast(160.dp)
    val isEvent = displayedPresentation is IslandPresentation.Event
    val hasSecondaryMedia = isEvent && media != null
    val compactWidth = minOf(if (isEvent) 218.dp else 206.dp, availableWidth)
    val expandedWidth = minOf(if (hasSecondaryMedia) 344.dp else 324.dp, availableWidth)
    val expandedEvent = (displayedPresentation as? IslandPresentation.Event)?.event
    val expandedBody = expandedEvent?.body.orEmpty()
    val bodySingleLineLimit = ((expandedWidth.value - 28f) / 5.5f).toInt().coerceAtLeast(18)
    val expandedHeight = when {
        hasSecondaryMedia -> 112.dp
        isEvent && expandedBody.isBlank() -> 58.dp
        isEvent && expandedBody.length > bodySingleLineLimit -> 82.dp
        isEvent -> 68.dp
        else -> 118.dp
    }
    val compactHeight = 44.dp
    val anchorLocalY = 26.dp
    val dropDistance = 38.dp
    val drawingBleed = 6.dp

    val rawProgress = morph.value.coerceAtLeast(0f)
    val geometryProgress = if (exiting) {
        exitShapeProgress(rawProgress, exitStartProgress)
    } else {
        rawProgress
    }
    val expansionProgress = NeckGeometry.smooth(expansion.value)

    val canvasWidth = if (displayedPresentation == null) {
        0.dp
    } else {
        (if (expandedContainer) expandedWidth else compactWidth) + drawingBleed * 2f
    }
    val dropBottom = dropDistance + compactHeight * 0.76f / 2f
    val expandedBottom = expandedHeight - compactHeight / 2f
    val canvasHeight = if (displayedPresentation == null) {
        0.dp
    } else {
        anchorLocalY + maxOf(dropBottom, expandedBottom) + 12.dp
    }

    val frame = with(density) {
        NeckGeometry.frame(
            progress = geometryProgress,
            expansion = expansionProgress,
            cx = canvasWidth.toPx() / 2f,
            cy = anchorLocalY.toPx(),
            holeRadius = IslandEventBus.cameraRadiusDp.dp.toPx(),
            compactW = compactWidth.toPx(),
            compactH = compactHeight.toPx(),
            expandedW = expandedWidth.toPx(),
            expandedH = expandedHeight.toPx(),
            expandedCorner = 30.dp.toPx(),
            dropDistance = dropDistance.toPx(),
        )
    }

    val contentReveal = if (exiting) {
        exitContentAlpha(rawProgress, exitStartProgress)
    } else {
        revealContent(geometryProgress.coerceIn(0f, 1f))
    }
    val contentAlpha = (contentOpacity.value * contentReveal).coerceIn(0f, 1f)
    val iconScale = 0.78f + 0.22f * contentAlpha
    val accent = when (val presentation = displayedPresentation) {
        is IslandPresentation.Event -> presentation.event.sourceAccentArgb
            ?.let(::Color)
            ?: Color(0xFFB7C7D9)
        is IslandPresentation.Media -> Color(0xFFB7C7D9)
        null -> Color(0xFFB7C7D9)
    }

    val bodyLeft = with(density) { (frame.bodyCenter.x - frame.bodyWidth / 2f).toDp() }
    val bodyTop = with(density) { (frame.bodyCenter.y - frame.bodyHeight / 2f).toDp() }
    val bodyWidth = with(density) { frame.bodyWidth.toDp() }
    val bodyHeight = with(density) { frame.bodyHeight.toDp() }
    val bodyCorner = with(density) { frame.bodyCorner.toDp() }

    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = FontFamily.SansSerif)
    ) {
        Box(
            modifier = Modifier
                .width(canvasWidth)
                .height(canvasHeight)
        ) {
            if (displayedPresentation != null && rawProgress > 0.001f) {
                NeckMorphSurface(
                    modifier = Modifier.fillMaxSize(),
                    frame = frame,
                )

                if (frame.bodyWidth > 1f && frame.bodyHeight > 1f) {
                    Box(
                        modifier = Modifier
                            .offset(x = bodyLeft, y = bodyTop)
                            .width(bodyWidth)
                            .height(bodyHeight)
                            .clip(RoundedCornerShape(bodyCorner))
                            .clickable { expanded = !expanded }
                            .pointerInput(mode) {
                                var accumulatedDrag = 0f
                                detectHorizontalDragGestures(
                                    onDragEnd = { accumulatedDrag = 0f },
                                    onDragCancel = { accumulatedDrag = 0f },
                                    onHorizontalDrag = { change, dragAmount ->
                                        accumulatedDrag += dragAmount
                                        if (abs(accumulatedDrag) >= 48f &&
                                            mode == PresentationKind.EVENT
                                        ) {
                                            IslandEventBus.browseNotifications(
                                                if (accumulatedDrag < 0f) 1 else -1
                                            )
                                            accumulatedDrag = 0f
                                        }
                                        change.consume()
                                    }
                                )
                            }
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(Color.White.copy(alpha = 0.12f))
                            )

                            val glintAlpha = if (!exiting && geometryProgress in 0.22f..0.64f) {
                                (1f - abs(geometryProgress - 0.43f) / 0.21f)
                                    .coerceIn(0f, 1f) * 0.12f
                            } else {
                                0f
                            }
                            if (glintAlpha > 0f) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth(0.72f)
                                        .height(1.dp)
                                        .graphicsLayer { alpha = glintAlpha }
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(Color.Transparent, Color.White, Color.Transparent)
                                            )
                                        )
                                )
                            }

                            AnimatedContent(
                                targetState = displayedPresentation,
                                contentKey = { it?.kind },
                                transitionSpec = {
                                    (fadeIn(tween(150)) togetherWith fadeOut(tween(110)))
                                },
                                label = "island-content",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        alpha = contentAlpha
                                        translationY = (1f - contentAlpha) * 5.dp.toPx()
                                        scaleX = 0.985f + 0.015f * contentAlpha
                                        scaleY = 0.94f + 0.06f * contentAlpha
                                    }
                            ) { presentation ->
                                when (presentation) {
                                    is IslandPresentation.Event -> {
                                        EventContent(
                                            event = presentation.event,
                                            count = IslandEventBus.activeNotificationCount,
                                            expanded = expansionProgress > 0.5f,
                                            media = media,
                                            accent = accent,
                                            iconScale = iconScale
                                        )
                                    }
                                    is IslandPresentation.Media -> {
                                        MediaContent(
                                            presentation.media,
                                            expansionProgress > 0.5f,
                                            accent,
                                            iconScale
                                        )
                                    }
                                    null -> Unit
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun revealContent(progress: Float): Float {
    val t = ((progress - 0.90f) / 0.10f).coerceIn(0f, 1f)
    return NeckGeometry.smooth(t)
}

private fun exitContentAlpha(progress: Float, startProgress: Float): Float {
    val start = startProgress.coerceAtLeast(0f)
    if (start <= 0f) return 0f
    val fadeEnd = start * 0.62f
    return ((progress - fadeEnd) / (start - fadeEnd).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
}

private fun exitShapeProgress(progress: Float, startProgress: Float): Float {
    val start = startProgress.coerceAtLeast(0f)
    if (start <= 0f) return 0f
    val fadeEnd = start * 0.62f
    return if (progress >= fadeEnd) {
        start
    } else {
        start * (progress / fadeEnd.coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
    }
}

private fun lerpDp(start: Dp, end: Dp, fraction: Float): Dp =
    start + (end - start) * fraction.coerceIn(0f, 1f)

@Composable
private fun EventContent(
    event: IslandEvent,
    count: Int,
    expanded: Boolean,
    media: MediaSnapshot?,
    accent: Color,
    iconScale: Float
) {
    if (!expanded) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SourceArtwork(event.sourceIcon, accent, 25.dp, iconScale)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    text = event.source.takeIf { event.kind == IslandEventKind.NOTIFICATION }
                        ?: event.title,
                    color = Color(0xFFF0F2F5),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (event.kind == IslandEventKind.NOTIFICATION && event.title != event.source) {
                    Text(
                        text = event.title,
                        color = Color(0xFFB8BEC7),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (count > 1) {
                Text(
                    text = count.toString(),
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SourceArtwork(event.sourceIcon, accent, 26.dp, iconScale)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = event.source,
                        color = accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = event.title,
                        color = Color(0xFFF1F2F4),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (count > 1) {
                    Text(
                        text = "$count",
                        color = Color(0xFF9BA4B0),
                        fontSize = 10.sp
                    )
                }
                if (event.pendingIntent != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "OPEN",
                        modifier = Modifier.clickable { sendPendingIntent(event.pendingIntent) },
                        color = accent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (event.body.isNotBlank()) {
                Text(
                    text = event.body,
                    color = Color(0xFFB8BEC7),
                    fontSize = 11.sp,
                    maxLines = if (media == null) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (media != null) {
                Spacer(Modifier.height(1.dp))
                InlineMediaControls(media, accent)
            }
        }
    }
}

@Composable
private fun MediaContent(media: MediaSnapshot, expanded: Boolean, accent: Color, iconScale: Float) {
    val artwork = remember(media.artwork) { media.artwork?.asImageBitmap() }
    if (!expanded) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AlbumArtwork(artwork, accent, 26.dp, iconScale)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    text = media.title,
                    color = Color(0xFFF0F2F5),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (media.isPlaying) media.artist.ifBlank { "Now playing" } else "Paused",
                    color = Color(0xFFABB2BC),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            PlaybackMark(media.isPlaying, accent)
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 13.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AlbumArtwork(artwork, accent, 42.dp, iconScale)
                Spacer(Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = media.title,
                        color = Color(0xFFF0F2F5),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = media.artist.ifBlank { if (media.isPlaying) "Now playing" else "Paused" },
                        color = Color(0xFFABB2BC),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                PlaybackMark(media.isPlaying, accent)
            }
            PlaybackProgress(media, accent, Modifier.fillMaxWidth())
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlaybackControl("‹‹") { MediaBridge.skipPrevious() }
                Spacer(Modifier.width(22.dp))
                PlaybackControl(if (media.isPlaying) "Ⅱ" else "▶", emphasized = true, accent) {
                    MediaBridge.togglePlayback()
                }
                Spacer(Modifier.width(22.dp))
                PlaybackControl("››") { MediaBridge.skipNext() }
            }
        }
    }
}

@Composable
private fun InlineMediaControls(media: MediaSnapshot, accent: Color) {
    val artwork = remember(media.artwork) { media.artwork?.asImageBitmap() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AlbumArtwork(artwork, accent, 24.dp)
        Spacer(Modifier.width(7.dp))
        Text(
            text = media.title,
            modifier = Modifier.weight(1f),
            color = Color(0xFFD8DDE4),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        PlaybackControl("‹") { MediaBridge.skipPrevious() }
        PlaybackControl(if (media.isPlaying) "Ⅱ" else "▶") { MediaBridge.togglePlayback() }
        PlaybackControl("›") { MediaBridge.skipNext() }
    }
}

@Composable
private fun PlaybackControl(
    label: String,
    emphasized: Boolean = false,
    accent: Color = Color(0xFFB7C7D9),
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(if (emphasized) 30.dp else 27.dp)
            .clip(CircleShape)
            .background(if (emphasized) accent.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (emphasized) Color.White else Color(0xFFD8DDE4),
            fontSize = if (emphasized) 13.sp else 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun PlaybackMark(playing: Boolean, accent: Color) {
    if (playing) {
        Row(
            modifier = Modifier.width(14.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(5.dp, 10.dp, 7.dp).forEach { barHeight ->
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(barHeight)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.85f))
                )
            }
        }
    } else {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(Color(0xFF747C87))
        )
    }
}

@Composable
private fun PlaybackProgress(media: MediaSnapshot, accent: Color, modifier: Modifier) {
    val fraction = if (media.durationMs > 0) {
        (media.positionMs.toFloat() / media.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    Canvas(
        modifier = modifier
            .height(12.dp)
            .pointerInput(media.durationMs) {
                detectTapGestures { offset ->
                    if (media.durationMs > 0 && size.width > 0) {
                        MediaBridge.seekTo(
                            (media.durationMs * (offset.x / size.width).coerceIn(0f, 1f)).toLong()
                        )
                    }
                }
            }
    ) {
        val trackHeight = 2.dp.toPx()
        val top = (size.height - trackHeight) / 2f
        drawRoundRect(
            color = Color.White.copy(alpha = 0.18f),
            topLeft = Offset(0f, top),
            size = Size(size.width, trackHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight)
        )
        drawRoundRect(
            color = accent,
            topLeft = Offset(0f, top),
            size = Size(size.width * fraction, trackHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight)
        )
    }
}

@Composable
private fun SourceArtwork(bitmap: android.graphics.Bitmap?, accent: Color, size: Dp, iconScale: Float) {
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    AlbumArtwork(image, accent, size, iconScale)
}

@Composable
private fun AlbumArtwork(image: ImageBitmap?, accent: Color, size: Dp, iconScale: Float = 1f) {
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = iconScale
                scaleY = iconScale
            }
            .clip(RoundedCornerShape(8.dp))
            .background(accent.copy(alpha = 0.13f)),
        contentAlignment = Alignment.Center
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Box(
                modifier = Modifier
                    .size(size * 0.24f)
                    .clip(CircleShape)
                    .background(accent)
            )
        }
    }
}

private fun sendPendingIntent(intent: PendingIntent?) {
    if (intent == null) return
    try {
        intent.send()
    } catch (error: PendingIntent.CanceledException) {
        Log.w(TAG, "Notification action is no longer available", error)
    }
}
