package com.stealthisland.app.ui

import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.provider.Settings
import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Image
import com.stealthisland.app.R
import com.stealthisland.app.core.AudioReactiveFrame
import com.stealthisland.app.core.IslandEvent
import com.stealthisland.app.core.IslandEventBus
import com.stealthisland.app.core.IslandEventKind
import com.stealthisland.app.core.IslandNotificationType
import com.stealthisland.app.core.NotificationDisplayStyle
import com.stealthisland.app.core.NotificationPrivacyMode
import com.stealthisland.app.core.NotificationAnimationStyle
import com.stealthisland.app.core.IslandNotificationAction
import com.stealthisland.app.core.MediaBridge
import com.stealthisland.app.core.estimatePlaybackPositionMs
import com.stealthisland.app.core.MediaSnapshot
import com.stealthisland.app.core.MediaQueueItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.min
import java.util.Locale

private val IslandViewportSizeDpVectorConverter = TwoWayConverter<IslandViewportSizeDp, AnimationVector2D>(
    convertToVector = { AnimationVector2D(it.widthDp, it.heightDp) },
    convertFromVector = { IslandViewportSizeDp(it.v1, it.v2) },
)

private const val TAG = "StealthIsland"
private const val ENTRANCE_DURATION_MS = 1_200
private const val EXPANDED_IDLE_COLLAPSE_MS = 5_500L

// Near-critically-damped, medium-speed motion: controlled settling without a mechanical snap.
private val ISLAND_EXPANSION_SPRING = spring<Float>(
    dampingRatio = 0.96f,
    stiffness = 220f,
    visibilityThreshold = 0.001f,
)

/** Bundled UI typeface keeps overlay typography consistent across Android OEM fonts. */
private val StealthIslandFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

private enum class PresentationKind {
    EVENT,
    MEDIA
}

/** Full player and queue are real overlay states, not separate activities. */
private enum class MediaPanelMode {
    CARD,
    PLAYER,
    QUEUE,
    OUTPUT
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
    var interactionVersion by remember { mutableIntStateOf(0) }
    var isInteracting by remember { mutableStateOf(false) }
    var mediaDetailsExpanded by remember { mutableStateOf(false) }
    var notificationQueueExpanded by remember { mutableStateOf(false) }
    var mediaPanelMode by remember { mutableStateOf(MediaPanelMode.CARD) }
    var favoriteMediaKeys by remember { mutableStateOf(emptySet<String>()) }

    // One progress value drives the complete camera -> drop -> capsule path and its reverse.
    val morph = remember { Animatable(0f) }
    val expansion = remember { Animatable(0f) }
    val contentOpacity = remember { Animatable(0f) }

    SideEffect {
        if (currentPresentation != null && displayedPresentation != currentPresentation) {
            displayedPresentation = currentPresentation
        }
    }

    LaunchedEffect(media?.mediaKey) {
        // Keep an immersive player or queue open while the source advances to another track.
        mediaDetailsExpanded = false
    }
    LaunchedEffect(
        (currentPresentation as? IslandPresentation.Event)?.event?.key,
        IslandEventBus.notificationPreferences.displayStyle
    ) {
        notificationQueueExpanded = false
        val incomingNotification = (currentPresentation as? IslandPresentation.Event)?.event
            ?.takeIf { it.kind == IslandEventKind.NOTIFICATION }
        val isPrioritySurface = incomingNotification?.notificationType in setOf(
            IslandNotificationType.CALL,
            IslandNotificationType.ALARM,
            IslandNotificationType.SYSTEM
        )
        if (incomingNotification != null &&
            (IslandEventBus.notificationPreferences.displayStyle == NotificationDisplayStyle.EXPANDED || isPrioritySurface)
        ) {
            expandedContainer = true
            expanded = true
        }
    }
    LaunchedEffect(media == null) {
        if (media == null) mediaPanelMode = MediaPanelMode.CARD
    }

    LaunchedEffect(hasPresentation) {
        if (hasPresentation) {
            exiting = false
            val activeNotification = (currentPresentation as? IslandPresentation.Event)?.event
                ?.takeIf { it.kind == IslandEventKind.NOTIFICATION }
            val isPrioritySurface = activeNotification?.notificationType in setOf(
                IslandNotificationType.CALL,
                IslandNotificationType.ALARM,
                IslandNotificationType.SYSTEM
            )
            expanded = activeNotification != null &&
                (IslandEventBus.notificationPreferences.displayStyle == NotificationDisplayStyle.EXPANDED || isPrioritySurface)
            expandedContainer = expanded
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
                        animationSpec = ISLAND_EXPANSION_SPRING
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

    // Keep the expanded card useful without letting it permanently cover content.
    // The idle timer pauses while a finger is down and restarts after each interaction.
    LaunchedEffect(expanded, hasPresentation, interactionVersion, isInteracting, mediaPanelMode) {
        if (expanded && hasPresentation && !isInteracting && mediaPanelMode == MediaPanelMode.CARD) {
            delay(EXPANDED_IDLE_COLLAPSE_MS)
            expanded = false
        }
    }

    LaunchedEffect(expanded, hasPresentation) {
        if (hasPresentation && !exiting) {
            if (expanded) {
                // Resize the touch/drawing window first. Wait for Compose and WindowManager to
                // apply the new width before animating the card geometry.
                expandedContainer = true
                // One frame is enough for the larger hit/draw viewport to be measured before
                // geometry begins moving. A second frame created a perceptible dead pause.
                withFrameNanos { }
                expansion.animateTo(
                    targetValue = 1f,
                    animationSpec = ISLAND_EXPANSION_SPRING
                )
            } else {
                expansion.animateTo(
                    targetValue = 0f,
                    animationSpec = ISLAND_EXPANSION_SPRING
                )
                // Shrink the hit/draw viewport only after the shape has returned to pill size.
                withFrameNanos { }
                expandedContainer = false
            }
        }
    }

    val mode = displayedPresentation?.kind
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    // One shared width system keeps media, notifications and mixed cards visually aligned.
    // Reserve the approved minimum 20dp margin on both sides of the display.
    val availableWidth = IslandViewportPolicy.availableWidthDp(configuration.screenWidthDp.toFloat()).dp
    val isEvent = displayedPresentation is IslandPresentation.Event
    val hasSecondaryMedia = isEvent && media != null
    val compactWidth = minOf(216.dp, availableWidth)
    val immersiveMedia = displayedPresentation is IslandPresentation.Media &&
        mediaPanelMode != MediaPanelMode.CARD
    val expandedWidth = if (immersiveMedia) availableWidth else minOf(324.dp, availableWidth)
    val expandedEvent = (displayedPresentation as? IslandPresentation.Event)?.event
    val expandedBody = expandedEvent?.body.orEmpty()
    val groupedEventCount = expandedEvent?.let { IslandEventBus.relatedNotifications(it).size } ?: 0
    val hasInlineReply = expandedEvent?.actions?.any { it.supportsInlineReply } == true
    val immersiveHeight = (configuration.screenHeightDp.dp - 112.dp).coerceIn(540.dp, 720.dp)
    val expandedHeight = when {
        isEvent && notificationQueueExpanded -> minOf(configuration.screenHeightDp.dp - 112.dp, 360.dp)
        hasSecondaryMedia -> 148.dp
        isEvent && expandedEvent?.notificationType == IslandNotificationType.CALL -> 172.dp
        isEvent && expandedEvent?.imagePreview != null && IslandEventBus.notificationPreferences.privacyMode == NotificationPrivacyMode.FULL_PREVIEW -> 214.dp
        isEvent && expandedEvent?.notificationType == IslandNotificationType.FILE -> 184.dp
        isEvent && groupedEventCount > 1 -> 206.dp
        isEvent && hasInlineReply -> 190.dp
        isEvent -> 170.dp
        displayedPresentation is IslandPresentation.Media -> when (mediaPanelMode) {
            // Reserve a dedicated lane for the three navigation chips. Details get their own
            // lower lane so borders and touch targets never collide during the height spring.
            MediaPanelMode.CARD -> if (mediaDetailsExpanded) 390.dp else 228.dp
            MediaPanelMode.PLAYER, MediaPanelMode.QUEUE -> immersiveHeight
            MediaPanelMode.OUTPUT -> minOf(immersiveHeight, 560.dp)
        }
        else -> 158.dp
    }
    // Width and height are one geometric decision. Animate them with one vector-backed
    // Animatable so a panel-mode change cannot let the two dimensions drift onto separate
    // timelines. The viewport is staged before the first geometry frame and only settles after
    // the latest request has completed. The signature dot-to-capsule Animatables above remain
    // deliberately independent and unchanged.
    val initialPanelSize = IslandViewportSizeDp(expandedWidth.value, expandedHeight.value)
    val expandedPanelMotion = remember {
        Animatable(
            initialValue = initialPanelSize,
            typeConverter = IslandViewportSizeDpVectorConverter,
            visibilityThreshold = IslandViewportSizeDp(0.5f, 0.5f),
            label = "island-expanded-panel-size"
        )
    }
    var viewportExpandedSize by remember { mutableStateOf(initialPanelSize) }
    val latestExpandedTarget by rememberUpdatedState(initialPanelSize)
    val latestExpandedContainer by rememberUpdatedState(expandedContainer)
    LaunchedEffect(expandedPanelMotion) {
        var requestId = 0
        snapshotFlow {
            latestExpandedContainer to latestExpandedTarget
        }.distinctUntilChanged().collect { (shouldExpand, target) ->
            val currentRequest = ++requestId

            if (!shouldExpand) {
                // The compact silhouette does not need expanded bounds. The surrounding
                // entrance/exit sequence has already completed its geometry fold before this
                // flag returns to false, so the viewport can settle immediately.
                expandedPanelMotion.snapTo(target)
                viewportExpandedSize = IslandViewportPolicy.settleSize(target)
            } else {
                val staged = IslandViewportPolicy.stageSize(viewportExpandedSize, target)
                if (staged != viewportExpandedSize) {
                    viewportExpandedSize = staged
                    // Give Compose measure/layout and WindowManager one pair of frames to
                    // observe the staged WRAP_CONTENT viewport before moving the visible body.
                    withFrameNanos { }
                    withFrameNanos { }
                }

                // Launch without cancelling the collector. A newer animateTo request is allowed
                // to retarget this Animatable from its current value and velocity.
                launch {
                    expandedPanelMotion.animateTo(
                        targetValue = target,
                        animationSpec = spring(dampingRatio = 0.90f, stiffness = 260f)
                    )
                    if (currentRequest == requestId) {
                        viewportExpandedSize = IslandViewportPolicy.settleSize(target)
                    }
                }
            }
        }
    }
    val animatedExpandedWidth = expandedPanelMotion.value.widthDp.dp
    val animatedExpandedHeight = expandedPanelMotion.value.heightDp.dp

    val compactHeight = 44.dp
    val anchorLocalY = 26.dp
    val dropDistance = 38.dp
    val drawingBleed = 10.dp

    val rawProgress = morph.value.coerceAtLeast(0f)
    val geometryProgress = if (exiting) {
        exitShapeProgress(rawProgress, exitStartProgress)
    } else {
        rawProgress
    }
    // The spring already provides the easing and carries velocity when the user reverses
    // direction. Applying another smoothstep here would distort that motion near both ends.
    val expansionProgress = expansion.value.coerceIn(0f, 1f)

    // The visible shape is animated independently from this touch/draw viewport. While a
    // transition is active, the viewport stays at the larger endpoint so the camera anchor
    // and centered canvas do not jump as the body grows or contracts.
    val canvasWidth = if (displayedPresentation == null) {
        0.dp
    } else {
        (if (expandedContainer) viewportExpandedSize.widthDp.dp else compactWidth) + drawingBleed * 2f
    }
    val dropBottom = dropDistance + compactHeight * 0.76f / 2f
    val compactCanvasHeight = IslandViewportPolicy.compactCanvasHeightDp(
        anchorLocalY.value, dropBottom.value, 12f
    ).dp
    val expandedCanvasHeight = IslandViewportPolicy.expandedCanvasHeightDp(
        anchorLocalY.value,
        dropBottom.value,
        viewportExpandedSize.heightDp,
        compactHeight.value,
        12f
    ).dp
    val canvasHeight = when {
        displayedPresentation == null -> 0.dp
        expandedContainer -> expandedCanvasHeight
        else -> compactCanvasHeight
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
            expandedW = animatedExpandedWidth.toPx(),
            expandedH = animatedExpandedHeight.toPx(),
            expandedCorner = 28.dp.toPx(),
            dropDistance = dropDistance.toPx(),
            liquidBulgeMax = 8.dp.toPx(),
        )
    }

    val contentReveal = if (exiting) {
        exitContentAlpha(rawProgress, exitStartProgress)
    } else {
        revealContent(geometryProgress.coerceIn(0f, 1f))
    }
    val contentAlpha = (contentOpacity.value * contentReveal).coerceIn(0f, 1f)
    val iconScale = 0.78f + 0.22f * contentAlpha
    val targetAccent = when (val presentation = displayedPresentation) {
        is IslandPresentation.Event -> Color(0xFFD78A9B)
        is IslandPresentation.Media -> Color(presentation.media.accentArgb)
        null -> Color(0xFFB7C7D9)
    }
    val targetAmbient = when (val presentation = displayedPresentation) {
        is IslandPresentation.Media -> Color(presentation.media.ambientArgb)
        else -> Color.Transparent
    }
    val isMediaPresentation = displayedPresentation is IslandPresentation.Media
    val accent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(durationMillis = 350),
        label = "album-accent"
    )
    val ambientTint by animateColorAsState(
        targetValue = targetAmbient,
        animationSpec = tween(durationMillis = 350),
        label = "album-ambient"
    )
    val isNotificationPresentation = displayedPresentation is IslandPresentation.Event &&
        (displayedPresentation as IslandPresentation.Event).event.kind == IslandEventKind.NOTIFICATION
    val islandBorder = when {
        isMediaPresentation -> accent.copy(alpha = 0.24f)
        isNotificationPresentation -> Color(0xFFD78A9B).copy(alpha = 0.18f)
        else -> Color.White.copy(alpha = 0.09f)
    }
    val islandTopEdge = when {
        isMediaPresentation -> accent.copy(alpha = 0.22f)
        isNotificationPresentation -> Color(0xFFD78A9B).copy(alpha = 0.18f)
        else -> Color.White.copy(alpha = 0.12f)
    }

    val bodyLeft = with(density) { (frame.bodyCenter.x - frame.bodyWidth / 2f).toDp() }
    val bodyTop = with(density) { (frame.bodyCenter.y - frame.bodyHeight / 2f).toDp() }
    val bodyWidth = with(density) { frame.bodyWidth.toDp() }
    val bodyHeight = with(density) { frame.bodyHeight.toDp() }
    val bodyCorner = with(density) { frame.bodyCorner.toDp() }

    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = StealthIslandFontFamily)
    ) {
        Box(
            modifier = Modifier
                .width(canvasWidth)
                .height(canvasHeight)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial
                        )
                        isInteracting = true
                        interactionVersion++
                        try {
                            // Initial pass observes taps on nested controls too. The finally
                            // block also clears the interaction timer after a cancelled gesture.
                            waitForUpOrCancellation(pass = PointerEventPass.Initial)
                        } finally {
                            isInteracting = false
                            interactionVersion++
                        }
                    }
                }
        ) {
            if (displayedPresentation != null && rawProgress > 0.001f) {
                NeckMorphSurface(
                    modifier = Modifier.fillMaxSize(),
                    frame = frame,
                    color = when {
                        isMediaPresentation -> Color(0xFF100B11)
                        isNotificationPresentation -> Color(0xFF0A0A0B)
                        else -> Color(0xFF10151C)
                    },
                    ambientColor = ambientTint,
                    borderColor = islandBorder,
                )

                if (frame.bodyWidth > 1f && frame.bodyHeight > 1f) {
                    Box(
                        modifier = Modifier
                            .offset(x = bodyLeft, y = bodyTop)
                            .width(bodyWidth)
                            .height(bodyHeight)
                            // Clip child content to the animated body's rounded bounds. Without
                            // this, full-size panel backgrounds can leak into the transparent
                            // corners while the liquid silhouette is still morphing.
                            .clip(RoundedCornerShape(bodyCorner))
                            .clickable { expanded = !expanded }
                            .pointerInput(mode) {
                                var accumulatedDrag = 0f
                                detectHorizontalDragGestures(
                                    onDragEnd = { accumulatedDrag = 0f },
                                    onDragCancel = { accumulatedDrag = 0f },
                                    onHorizontalDrag = { change, dragAmount ->
                                        accumulatedDrag += dragAmount
                                        if (abs(accumulatedDrag) >= 48f && mode == PresentationKind.EVENT) {
                                            if (IslandEventBus.activeNotificationCount > 1) {
                                                IslandEventBus.browseNotifications(if (accumulatedDrag < 0f) 1 else -1)
                                            } else if (accumulatedDrag < 0f) {
                                                IslandEventBus.dismissSelectedNotification()
                                            }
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
                                    .background(islandTopEdge)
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
                                contentKey = {
                                    when (it) {
                                        is IslandPresentation.Event -> "event:${it.event.key}"
                                        is IslandPresentation.Media -> "media"
                                        null -> "idle"
                                    }
                                },
                                transitionSpec = {
                                    when (IslandEventBus.notificationPreferences.animationStyle) {
                                        NotificationAnimationStyle.SMOOTH_SLIDE ->
                                            (slideInHorizontally(tween(230)) { it / 12 } + fadeIn(tween(190))) togetherWith
                                                (slideOutHorizontally(tween(180)) { -it / 16 } + fadeOut(tween(140)))
                                        NotificationAnimationStyle.FADE, NotificationAnimationStyle.MINIMAL ->
                                            fadeIn(tween(170)) togetherWith fadeOut(tween(140))
                                        NotificationAnimationStyle.SPRING ->
                                            (slideInHorizontally(spring(dampingRatio = 0.86f, stiffness = 420f)) { it / 14 } + fadeIn(tween(160))) togetherWith
                                                (slideOutHorizontally(tween(160)) { -it / 18 } + fadeOut(tween(130)))
                                        NotificationAnimationStyle.LIQUID_MORPH ->
                                            (fadeIn(tween(210)) + slideInHorizontally(tween(260)) { it / 18 }) togetherWith
                                                (fadeOut(tween(150)) + slideOutHorizontally(tween(180)) { -it / 20 })
                                    }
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
                                            relatedNotifications = IslandEventBus.relatedNotifications(presentation.event),
                                            queueExpanded = notificationQueueExpanded,
                                            onQueueToggle = {
                                                notificationQueueExpanded = !notificationQueueExpanded
                                                if (!expanded) expanded = true
                                            },
                                            onQueueSelect = { key ->
                                                IslandEventBus.selectNotification(key)
                                                notificationQueueExpanded = false
                                            },
                                            accent = accent,
                                            iconScale = iconScale
                                        )
                                    }
                                    is IslandPresentation.Media -> {
                                        MediaContent(
                                            media = presentation.media,
                                            expansionProgress = expansionProgress,
                                            expanded = expanded,
                                            accent = accent,
                                            ambientTint = ambientTint,
                                            detailsExpanded = mediaDetailsExpanded,
                                            onDetailsToggle = { mediaDetailsExpanded = !mediaDetailsExpanded },
                                            panelMode = mediaPanelMode,
                                            onPanelModeChange = { targetMode ->
                                                mediaPanelMode = targetMode
                                                mediaDetailsExpanded = false
                                                if (targetMode != MediaPanelMode.CARD) {
                                                    // Stage the larger WindowManager viewport in the
                                                    // same state change as the requested panel so
                                                    // the shape can morph inside stable bounds.
                                                    expandedContainer = true
                                                    expanded = true
                                                }
                                            },
                                            isFavorite = presentation.media.mediaKey in favoriteMediaKeys,
                                            onFavoriteToggle = {
                                                val key = presentation.media.mediaKey
                                                favoriteMediaKeys = if (key in favoriteMediaKeys) {
                                                    favoriteMediaKeys - key
                                                } else {
                                                    favoriteMediaKeys + key
                                                }
                                            },
                                            iconScale = iconScale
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

private fun lerpFloat(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction.coerceIn(0f, 1f)

@Composable
private fun EventContent(
    event: IslandEvent,
    count: Int,
    expanded: Boolean,
    media: MediaSnapshot?,
    relatedNotifications: List<IslandEvent>,
    queueExpanded: Boolean,
    onQueueToggle: () -> Unit,
    onQueueSelect: (String) -> Unit,
    accent: Color,
    iconScale: Float
) {
    val prefs = IslandEventBus.notificationPreferences
    val isNotification = event.kind == IslandEventKind.NOTIFICATION
    val context = LocalContext.current
    val keyguardManager = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    // Apply the lock-screen privacy override to already-visible events too, not only to
    // notifications that happened to arrive while the device was locked.
    val deviceLocked = keyguardManager?.isKeyguardLocked == true
    val privacy = when {
        isNotification && deviceLocked -> NotificationPrivacyMode.APP_ONLY
        isNotification -> prefs.privacyMode
        else -> NotificationPrivacyMode.FULL_PREVIEW
    }
    val sender = when {
        privacy == NotificationPrivacyMode.APP_ONLY -> ""
        privacy == NotificationPrivacyMode.HIDE_SENDER -> ""
        else -> event.senderName.ifBlank { event.title }
    }
    val message = when (privacy) {
        NotificationPrivacyMode.HIDE_CONTENT -> "Message preview hidden"
        NotificationPrivacyMode.APP_ONLY -> ""
        else -> event.body
    }
    val appAccent = event.sourceAccentArgb?.let { Color(it) } ?: accent
    val visibleSenderArtwork = if (deviceLocked) event.sourceIcon else event.senderAvatar ?: event.sourceIcon
    val eventAccent = when (event.notificationType) {
        IslandNotificationType.CALL -> Color(0xFFE07883)
        IslandNotificationType.ALARM -> Color(0xFFE3B078)
        IslandNotificationType.SYSTEM -> Color(0xFFE8A6B5)
        else -> accent
    }
    var headerRevealed by remember(event.key, expanded) { mutableStateOf(false) }
    var bodyRevealed by remember(event.key, expanded) { mutableStateOf(false) }
    LaunchedEffect(event.key, expanded) {
        headerRevealed = false
        bodyRevealed = false
        delay(45)
        headerRevealed = true
        delay(70)
        bodyRevealed = true
    }
    val headerAlpha by animateFloatAsState(
        targetValue = if (headerRevealed) 1f else 0f,
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "notification-header-stagger"
    )
    val bodyAlpha by animateFloatAsState(
        targetValue = if (bodyRevealed) 1f else 0f,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "notification-body-stagger"
    )
    var replyText by remember(event.key) { mutableStateOf("") }
    val replyAction = event.actions.firstOrNull { it.supportsInlineReply }
    val actionList = event.actions
        .filterNot { it.supportsInlineReply }
        .sortedBy { action ->
            val label = action.title.lowercase()
            when {
                label.contains("answer") || label.contains("accept") || label.contains("stop") || label.contains("snooze") -> 0
                label.contains("mark") && label.contains("read") -> 1
                label.contains("open") || label.contains("view") -> 2
                else -> 3
            }
        }
    val isCall = event.notificationType == IslandNotificationType.CALL
    val typeLabel = when (event.notificationType) {
        IslandNotificationType.CALL -> "INCOMING CALL"
        IslandNotificationType.ALARM -> "ALARM"
        IslandNotificationType.IMAGE -> "IMAGE SHARED"
        IslandNotificationType.FILE -> "FILE UPDATE"
        IslandNotificationType.SYSTEM -> "SYSTEM ALERT"
        IslandNotificationType.GROUPED_MESSAGE -> "GROUPED MESSAGE"
        IslandNotificationType.MESSAGE -> "NEW MESSAGE"
    }

    if (expanded && queueExpanded && isNotification) {
        NotificationQueueOverview(
            notifications = IslandEventBus.queuedNotifications,
            privacy = privacy,
            accent = eventAccent,
            onSelect = onQueueSelect,
            onClose = onQueueToggle
        )
        return
    }

    if (!expanded) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = headerAlpha
                    translationY = (1f - headerAlpha) * 4.dp.toPx()
                }
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SourceArtwork(visibleSenderArtwork, appAccent, 25.dp, iconScale)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    text = when {
                        !isNotification -> event.title
                        privacy == NotificationPrivacyMode.APP_ONLY -> event.source
                        else -> event.source
                    },
                    color = Color(0xFFF5F0F2),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isNotification && privacy != NotificationPrivacyMode.APP_ONLY && prefs.displayStyle != NotificationDisplayStyle.MINIMAL) {
                    val compactPreview = when (privacy) {
                        NotificationPrivacyMode.HIDE_SENDER -> message
                        else -> if (message.isNotBlank() && sender.isNotBlank()) "$sender · ${message.take(34)}" else sender.ifBlank { message }
                    }
                    if (compactPreview.isNotBlank()) {
                        Text(
                            text = compactPreview,
                            modifier = Modifier.graphicsLayer {
                                alpha = bodyAlpha
                                translationY = (1f - bodyAlpha) * 3.dp.toPx()
                            },
                            color = Color(0xFFB9A7AD),
                            fontSize = 9.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else if (!isNotification && event.body.isNotBlank()) {
                    Text(event.body, color = Color(0xFFB9A7AD), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (count > 1) {
                Box(
                    modifier = Modifier
                        .background(Color(0xFF7A1E3A).copy(alpha = 0.20f), CircleShape)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(count.toString(), color = Color(0xFFE8A6B5), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            modifier = Modifier.graphicsLayer {
                alpha = headerAlpha
                translationY = (1f - headerAlpha) * 4.dp.toPx()
            },
            verticalAlignment = Alignment.CenterVertically
        ) {
            SourceArtwork(visibleSenderArtwork, appAccent, if (isCall) 38.dp else 30.dp, iconScale)
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = if (isNotification) typeLabel else event.source,
                    color = eventAccent,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.05.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when (privacy) {
                        NotificationPrivacyMode.APP_ONLY -> event.source
                        NotificationPrivacyMode.HIDE_SENDER -> "New message"
                        else -> sender.ifBlank { event.title }
                    },
                    color = Color(0xFFF5F0F2),
                    fontSize = if (isCall) 14.sp else 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = notificationAgeLabel(event.postedAtMs),
                color = Color(0xFFB9A7AD),
                fontSize = 9.sp,
                maxLines = 1
            )
            if (count > 1) {
                Spacer(Modifier.width(6.dp))
                Text("$count", color = eventAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (message.isNotBlank()) {
            Text(
                text = message,
                modifier = Modifier.graphicsLayer {
                    alpha = bodyAlpha
                    translationY = (1f - bodyAlpha) * 4.dp.toPx()
                },
                color = Color(0xFFE6DDE0),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = if (isCall) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (event.imagePreview != null && privacy == NotificationPrivacyMode.FULL_PREVIEW) {
            Image(
                bitmap = event.imagePreview.asImageBitmap(),
                contentDescription = "Shared image preview",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop
            )
        }

        if (event.notificationType == IslandNotificationType.FILE) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = event.fileName.ifBlank { "File transfer" },
                    color = Color(0xFFF5F0F2),
                    fontSize = 10.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!event.fileProgressIndeterminate && event.fileProgressMax > 0) {
                    Text("${(event.fileProgress * 100 / event.fileProgressMax).coerceIn(0, 100)}%", color = eventAccent, fontSize = 9.sp)
                }
            }
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color(0xFF3A2B32))) {
                val fraction = if (event.fileProgressMax > 0) (event.fileProgress.toFloat() / event.fileProgressMax).coerceIn(0f, 1f) else 0.32f
                Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(accent, CircleShape))
            }
        }

        val groupRows = if (privacy == NotificationPrivacyMode.FULL_PREVIEW && relatedNotifications.size > 1) {
            relatedNotifications.filter { it.key != event.key }.take(2)
        } else emptyList()
        if (groupRows.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF171417), RoundedCornerShape(12.dp))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("${event.source.uppercase()}  ·  ${relatedNotifications.size} UPDATES", color = eventAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                groupRows.forEach { grouped ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(grouped.senderName.ifBlank { grouped.title }, color = Color(0xFFE6DDE0), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(74.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(grouped.body, color = Color(0xFFB9A7AD), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        if (isNotification && replyAction != null && !isCall && privacy == NotificationPrivacyMode.FULL_PREVIEW) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color(0xFF171417))
                    .border(1.dp, Color(0xFF7A1E3A).copy(alpha = 0.45f), RoundedCornerShape(13.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = replyText,
                    onValueChange = { replyText = it.take(180) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color(0xFFF5F0F2), fontSize = 10.sp),
                    decorationBox = { inner ->
                        Box {
                            if (replyText.isBlank()) Text("Reply privately…", color = Color(0xFF8F7B82), fontSize = 10.sp)
                            inner()
                        }
                    }
                )
                Text(
                    "SEND",
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = replyText.isNotBlank()) {
                            sendRemoteInput(action = replyAction, reply = replyText, context = context)
                            replyText = ""
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    color = if (replyText.isNotBlank()) accent else Color(0xFF77646C),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
            }
        }

        // Lock-screen privacy hides personal content, but safety-critical call/alarm
        // controls remain available so the user can answer, reject, snooze or stop them.
        val allowPriorityActionsInAppOnly = isCall || event.notificationType == IslandNotificationType.ALARM
        if (isNotification && (privacy != NotificationPrivacyMode.APP_ONLY || allowPriorityActionsInAppOnly)) {
            val actionsToShow = when {
                isCall -> actionList.filter { it.title.contains("answer", true) || it.title.contains("accept", true) || it.title.contains("decline", true) || it.title.contains("reject", true) }.take(2)
                else -> actionList.take(2)
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (count > 1) {
                    NotificationActionPill("QUEUE $count", eventAccent, Modifier.widthIn(min = 64.dp, max = 104.dp), onClick = onQueueToggle)
                }
                if (!isCall && event.pendingIntent != null) {
                    NotificationActionPill("OPEN", eventAccent, Modifier.widthIn(min = 64.dp, max = 104.dp)) { sendPendingIntent(event.pendingIntent) }
                }
                actionsToShow.forEach { action ->
                    NotificationActionPill(
                        label = action.title.uppercase().take(13),
                        accent = if (isCall && (action.title.contains("answer", true) || action.title.contains("accept", true))) Color(0xFFD78A9B) else eventAccent,
                        modifier = Modifier.widthIn(min = 64.dp, max = 112.dp)
                    ) { sendNotificationAction(action) }
                }
                if (event.deleteIntent != null && !event.ongoing) {
                    NotificationActionPill("DISMISS", eventAccent.copy(alpha = 0.8f), Modifier.widthIn(min = 64.dp, max = 104.dp)) {
                        sendPendingIntent(event.deleteIntent)
                        IslandEventBus.removeNotification(event.key)
                    }
                }
            }
        } else if (media != null) {
            InlineMediaControls(media, accent)
        }
    }
}

@Composable
private fun NotificationQueueOverview(
    notifications: List<IslandEvent>,
    privacy: NotificationPrivacyMode,
    accent: Color,
    onSelect: (String) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("NOTIFICATION QUEUE", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Text("${notifications.size} waiting", color = Color(0xFFF5F0F2), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                "CLOSE",
                modifier = Modifier
                    .clip(RoundedCornerShape(11.dp))
                    .background(accent.copy(alpha = 0.13f))
                    .clickable(onClick = onClose)
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                color = accent,
                fontSize = 8.sp,
                fontWeight = FontWeight.Bold
            )
        }
        notifications.take(4).forEachIndexed { index, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(if (index == 0) Color(0xFF302027) else Color(0xFF171417))
                    .border(1.dp, if (index == 0) accent.copy(alpha = 0.42f) else Color(0xFF3D3036), RoundedCornerShape(13.dp))
                    .clickable { onSelect(item.key) }
                    .padding(horizontal = 9.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SourceArtwork(item.sourceIcon, accent, 28.dp, 1f)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.source, color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (privacy != NotificationPrivacyMode.APP_ONLY) {
                        Text(
                            if (privacy == NotificationPrivacyMode.HIDE_SENDER) "New message" else item.senderName.ifBlank { item.title },
                            color = Color(0xFFF5F0F2),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (privacy == NotificationPrivacyMode.FULL_PREVIEW || privacy == NotificationPrivacyMode.HIDE_SENDER) {
                        Text(item.body, color = Color(0xFFB9A7AD), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else if (privacy == NotificationPrivacyMode.HIDE_CONTENT) {
                        Text("Preview hidden", color = Color(0xFF8F7B82), fontSize = 9.sp, maxLines = 1)
                    }
                }
                Text("${index + 1}", color = Color(0xFFB9A7AD), fontSize = 9.sp)
            }
        }
        if (notifications.size > 4) {
            Text("+${notifications.size - 4} MORE NOTIFICATIONS", color = Color(0xFFB9A7AD), fontSize = 8.sp, letterSpacing = 0.8.sp)
        }
    }
}

@Composable
private fun NotificationActionPill(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.12f))
            .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.45.sp, maxLines = 1)
    }
}

private fun sendNotificationAction(action: IslandNotificationAction) {
    try {
        action.pendingIntent.send()
    } catch (error: PendingIntent.CanceledException) {
        Log.w(TAG, "Notification action is no longer available", error)
    }
}

private fun sendRemoteInput(action: IslandNotificationAction, reply: String, context: Context) {
    if (action.remoteInputs.isEmpty() || reply.isBlank()) return
    try {
        val fillIn = Intent()
        val results = android.os.Bundle().apply {
            action.remoteInputs.forEach { input ->
                if (input.allowFreeFormInput) putCharSequence(input.resultKey, reply)
            }
        }
        RemoteInput.addResultsToIntent(action.remoteInputs.toTypedArray(), fillIn, results)
        action.pendingIntent.send(context, 0, fillIn)
    } catch (error: Exception) {
        Log.w(TAG, "Unable to send inline notification reply", error)
    }
}

private fun notificationAgeLabel(postedAtMs: Long): String {
    val ageSeconds = ((System.currentTimeMillis() - postedAtMs).coerceAtLeast(0L) / 1_000L)
    return when {
        ageSeconds < 60L -> "NOW"
        ageSeconds < 3_600L -> "${ageSeconds / 60L}M"
        ageSeconds < 86_400L -> "${ageSeconds / 3_600L}H"
        else -> "1D+"
    }
}

@Composable
private fun MediaContent(
    media: MediaSnapshot,
    expansionProgress: Float,
    expanded: Boolean,
    accent: Color,
    ambientTint: Color,
    detailsExpanded: Boolean,
    onDetailsToggle: () -> Unit,
    panelMode: MediaPanelMode,
    onPanelModeChange: (MediaPanelMode) -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    iconScale: Float
) {
    val liveAudioFrame = IslandEventBus.audioReactiveFrame
    var frozenAudioFrame by remember(media.mediaKey) { mutableStateOf(AudioReactiveFrame.EMPTY) }
    LaunchedEffect(liveAudioFrame, media.mediaKey) {
        if (liveAudioFrame.hasSignal) frozenAudioFrame = liveAudioFrame
    }
    // Never keep an old loud frame alive during a quiet passage. While playing, the newest
    // capture (including a silent frame) is authoritative; only pause freezes the last signal.
    val audioFrame = if (media.isPlaying) liveAudioFrame else frozenAudioFrame
    val artwork = remember(media.artwork) { media.artwork?.asImageBitmap() }

    AnimatedContent(
        targetState = panelMode,
        transitionSpec = {
            val movingForward = targetState.ordinal > initialState.ordinal
            val enterOffset: (Int) -> Int = { width -> if (movingForward) width / 16 else -width / 16 }
            val exitOffset: (Int) -> Int = { width -> if (movingForward) -width / 20 else width / 20 }
            (fadeIn(tween(230, easing = FastOutSlowInEasing)) +
                slideInHorizontally(
                    animationSpec = tween(280, easing = FastOutSlowInEasing),
                    initialOffsetX = enterOffset
                )) togetherWith
                (fadeOut(tween(175, easing = FastOutSlowInEasing)) +
                    slideOutHorizontally(
                        animationSpec = tween(220, easing = FastOutSlowInEasing),
                        targetOffsetX = exitOffset
                    ))
        },
        label = "apocalypse-media-panel-transition"
    ) { targetMode ->
        when (targetMode) {
            MediaPanelMode.PLAYER -> ImmersivePlayerContent(
                media = media,
                artwork = artwork,
                accent = accent,
                audioFrame = audioFrame,
                isFavorite = isFavorite,
                onFavoriteToggle = onFavoriteToggle,
                onBack = { onPanelModeChange(MediaPanelMode.CARD) },
                onOpenQueue = { onPanelModeChange(MediaPanelMode.QUEUE) },
                onOpenOutput = { onPanelModeChange(MediaPanelMode.OUTPUT) }
            )
            MediaPanelMode.QUEUE -> QueuePanelContent(
                media = media,
                accent = accent,
                onBack = { onPanelModeChange(MediaPanelMode.CARD) },
                onOpenPlayer = { onPanelModeChange(MediaPanelMode.PLAYER) }
            )
            MediaPanelMode.OUTPUT -> AudioOutputPanel(
                accent = accent,
                onBack = { onPanelModeChange(MediaPanelMode.PLAYER) }
            )
            MediaPanelMode.CARD -> MediaCardContent(
                media = media,
                expansionProgress = expansionProgress,
                expanded = expanded,
                accent = accent,
                ambientTint = ambientTint,
                detailsExpanded = detailsExpanded,
                onDetailsToggle = onDetailsToggle,
                onOpenPlayer = { onPanelModeChange(MediaPanelMode.PLAYER) },
                onOpenQueue = { onPanelModeChange(MediaPanelMode.QUEUE) },
                isFavorite = isFavorite,
                onFavoriteToggle = onFavoriteToggle,
                audioFrame = audioFrame,
                iconScale = iconScale
            )
        }
    }
}

@Composable
private fun MediaCardContent(
    media: MediaSnapshot,
    expansionProgress: Float,
    expanded: Boolean,
    accent: Color,
    ambientTint: Color,
    detailsExpanded: Boolean,
    onDetailsToggle: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenQueue: () -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    audioFrame: AudioReactiveFrame,
    iconScale: Float
) {
    val artwork = remember(media.artwork) { media.artwork?.asImageBitmap() }
    val audioStatus = IslandEventBus.audioReactiveStatus
    val palette = remember(accent) { apocalypsePalette(accent) }
    val progress = expansionProgress.coerceIn(0f, 1f)

    // Keep one shared header alive through the camera -> capsule -> card morph.
    val horizontalPadding = lerpDp(10.dp, 16.dp, progress)
    val artworkSize = lerpDp(26.dp, 50.dp, progress)
    val headerTop = lerpDp(8.dp, 9.dp, progress)
    val artworkGap = lerpDp(8.dp, 11.dp, progress)
    val titleSize = lerpFloat(11f, 13f, progress).sp
    val artistSize = lerpFloat(10f, 10.5f, progress).sp

    val progressReveal = NeckGeometry.smooth(((progress - 0.08f) / 0.62f).coerceIn(0f, 1f))
    val controlsReveal = NeckGeometry.smooth(((progress - 0.22f) / 0.68f).coerceIn(0f, 1f))
    val detailsReveal = NeckGeometry.smooth(((progress - 0.52f) / 0.42f).coerceIn(0f, 1f))
    val detailsLayerProgress by animateFloatAsState(
        targetValue = if (detailsExpanded) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 390f),
        label = "track-details-reveal"
    )
    // Don't allow the seek bar or transport controls to steal taps while the card is morphing.
    val controlsEnabled = expanded && progress >= 0.97f
    val sourceLabel = media.sourceAppName.ifBlank { "MEDIA PLAYER" }.uppercase(Locale.getDefault())
    val audioLabel = when (audioStatus) {
        com.stealthisland.app.core.AudioReactiveStatus.ACTIVE -> "LIVE ANALYSIS"
        com.stealthisland.app.core.AudioReactiveStatus.PERMISSION_REQUIRED -> "PERMISSION NEEDED"
        com.stealthisland.app.core.AudioReactiveStatus.UNAVAILABLE -> "UNAVAILABLE"
        com.stealthisland.app.core.AudioReactiveStatus.WAITING_FOR_PLAYBACK -> "WAITING FOR MUSIC"
        com.stealthisland.app.core.AudioReactiveStatus.WAITING_FOR_ISLAND -> "WAITING FOR ISLAND"
        com.stealthisland.app.core.AudioReactiveStatus.PAUSED_FOR_SCREEN -> "SCREEN PAUSED"
        com.stealthisland.app.core.AudioReactiveStatus.OFF -> "DISABLED"
        else -> "UNAVAILABLE"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Artwork atmosphere: low-opacity cover art and two restrained colour washes.
        // The image is decorative only; text and controls remain on a graphite veil.
        if (progress > 0.34f && artwork != null) {
            Image(
                bitmap = artwork,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = 0.16f * progress
                        scaleX = 1.22f
                        scaleY = 1.22f
                    },
                contentScale = ContentScale.Crop
            )
        }
        if (progress > 0.34f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                ambientTint.copy(alpha = 0.58f * progress),
                                palette.surface.copy(alpha = 0.74f),
                                palette.background.copy(alpha = 0.94f)
                            ),
                            start = Offset.Zero,
                            end = Offset(900f, 520f)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 54.dp, y = (-92).dp)
                    .size(210.dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.28f * progress), Color.Transparent)
                        ),
                        CircleShape
                    )
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding)
                .offset(y = headerTop),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(artworkGap)
        ) {
            AlbumArtwork(artwork, accent, artworkSize, iconScale)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                if (progress > 0.30f) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(if (media.isPlaying) accent else Color(0xFF78818D))
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (media.isPlaying) "NOW PLAYING" else "PLAYBACK PAUSED",
                            color = accent.copy(alpha = 0.92f),
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.9.sp,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = sourceLabel,
                            color = Color(0xFF818B99),
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.55.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Crossfade(
                    targetState = media.title,
                    animationSpec = tween(240),
                    label = "media-title-crossfade"
                ) { title ->
                    Text(
                        text = title,
                        color = palette.primaryText,
                        fontSize = titleSize,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = if (expanded && progress > 0.90f) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Crossfade(
                    targetState = media.artist.ifBlank { "Unknown artist" },
                    animationSpec = tween(240),
                    label = "media-artist-crossfade"
                ) { artist ->
                    Text(
                        text = artist,
                        color = palette.secondaryText,
                        fontSize = artistSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                PlaybackMark(media.isPlaying, accent, audioFrame)
                if (progress > 0.68f) {
                    FavoriteAction(
                        isFavorite = isFavorite,
                        accent = palette.highlight,
                        size = 30.dp,
                        onClick = onFavoriteToggle
                    )
                }
            }
        }

        if (progress > 0.02f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .offset(y = 72.dp)
                    .graphicsLayer {
                        alpha = progressReveal
                        translationY = (1f - progressReveal) * 5.dp.toPx()
                        scaleY = 0.97f + 0.03f * progressReveal
                    }
            ) {
                PlaybackProgress(
                    media = media,
                    accent = accent,
                    audioFrame = audioFrame,
                    modifier = Modifier.fillMaxWidth(),
                    seekEnabled = controlsEnabled && media.canSeek
                )
            }
        }

        if (progress > 0.08f) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp)
                    .offset(y = 101.dp)
                    .graphicsLayer {
                        alpha = controlsReveal
                        translationY = (1f - controlsReveal) * 7.dp.toPx()
                        scaleX = 0.96f + 0.04f * controlsReveal
                        scaleY = 0.96f + 0.04f * controlsReveal
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlaybackControl("‹‹", large = true, enabled = controlsEnabled && media.canSkipPrevious) {
                    MediaBridge.skipPrevious()
                }
                PlaybackControl(
                    if (media.isPlaying) "Ⅱ" else "▶",
                    emphasized = true,
                    accent = accent,
                    large = true,
                    enabled = controlsEnabled && media.canTogglePlayback
                ) {
                    MediaBridge.togglePlayback()
                }
                PlaybackControl("››", large = true, enabled = controlsEnabled && media.canSkipNext) {
                    MediaBridge.skipNext()
                }
            }
        }

        if (progress > 0.36f) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .offset(y = 174.dp)
                    .graphicsLayer {
                        alpha = controlsReveal
                        translationY = (1f - controlsReveal) * 5.dp.toPx()
                    },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ApocalypseActionChip(
                    label = "QUEUE",
                    accent = accent,
                    enabled = controlsEnabled,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenQueue
                )
                ApocalypseActionChip(
                    label = if (detailsExpanded) "DETAILS  −" else "DETAILS  +",
                    accent = accent,
                    enabled = controlsEnabled,
                    modifier = Modifier.weight(1f),
                    selected = detailsExpanded,
                    onClick = onDetailsToggle
                )
                ApocalypseActionChip(
                    label = "PLAYER",
                    accent = accent,
                    enabled = controlsEnabled,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenPlayer
                )
            }
        }

        if (detailsLayerProgress > 0.01f && progress > 0.42f) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 13.dp)
                    .offset(y = 224.dp)
                    .graphicsLayer {
                        alpha = detailsReveal * detailsLayerProgress
                        translationY = (1f - detailsLayerProgress) * 6.dp.toPx()
                    }
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                accent.copy(alpha = 0.13f),
                                palette.surface.copy(alpha = 0.90f)
                            )
                        )
                    )
                    .border(0.9.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 11.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "TRACK DETAILS",
                        color = accent.copy(alpha = 0.92f),
                        fontSize = 7.4.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.05.sp
                    )
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (media.isPlaying) accent else Color(0xFF78818D))
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (media.isPlaying) "ACTIVE SESSION" else "PAUSED SESSION",
                        color = palette.secondaryText.copy(alpha = 0.82f),
                        fontSize = 6.8.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.45.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaDetailCell(
                        label = "SOURCE",
                        value = media.sourceAppName.ifBlank { "Unknown player" },
                        accent = accent,
                        modifier = Modifier.weight(1f)
                    )
                    MediaDetailCell(
                        label = "ALBUM",
                        value = media.album.ifBlank { "Not provided" },
                        accent = accent,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaDetailCell(
                        label = "PLAYBACK",
                        value = if (media.isPlaying) "Playing" else "Paused",
                        accent = accent,
                        modifier = Modifier.weight(1f)
                    )
                    MediaDetailCell(
                        label = "AUDIO REACTIVITY",
                        value = audioLabel,
                        accent = accent,
                        modifier = Modifier.weight(1f)
                    )
                }
                // Navigation lives in the dedicated chip row above. Avoid duplicate
                // actions here; this panel is for metadata, not a second toolbar.
            }
        }
    }
}

private data class ApocalypsePalette(
    val background: Color,
    val surface: Color,
    val raised: Color,
    val accent: Color,
    val highlight: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val mutedText: Color,
    val rail: Color
)

private fun apocalypseBlend(start: Color, end: Color, amount: Float): Color {
    val t = amount.coerceIn(0f, 1f)
    return Color(
        red = start.red + (end.red - start.red) * t,
        green = start.green + (end.green - start.green) * t,
        blue = start.blue + (end.blue - start.blue) * t,
        alpha = 1f
    )
}

/** Apocalypse keeps its AMOLED charcoal foundation and lets artwork colour tint the surfaces. */
private fun apocalypsePalette(accent: Color): ApocalypsePalette {
    val safeAccent = if (accent == Color.Transparent) Color(0xFFC77B8A) else accent
    return ApocalypsePalette(
        background = apocalypseBlend(Color(0xFF0B080D), safeAccent, 0.07f),
        surface = apocalypseBlend(Color(0xFF151016), safeAccent, 0.10f),
        raised = apocalypseBlend(Color(0xFF211720), safeAccent, 0.14f),
        accent = safeAccent,
        highlight = apocalypseBlend(safeAccent, Color(0xFFF0DCD7), 0.40f),
        primaryText = Color(0xFFF5EEE9),
        secondaryText = Color(0xFFC5B4B5),
        mutedText = Color(0xFF8F7F85),
        rail = apocalypseBlend(Color(0xFF382B34), safeAccent, 0.20f)
    )
}

@Composable
private fun ApocalypseActionChip(
    label: String,
    accent: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "apocalypse-chip-press"
    )
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(shape)
            .background(accent.copy(alpha = when {
                !enabled -> 0.055f
                selected -> 0.23f
                pressed -> 0.19f
                else -> 0.11f
            }))
            .border(0.85.dp, accent.copy(alpha = if (selected) 0.52f else 0.28f), shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .padding(horizontal = 7.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (enabled) apocalypseBlend(accent, Color(0xFFF0DCD7), 0.35f) else Color(0xFF80747A),
            fontSize = 7.6.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.35.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ImmersivePlayerContent(
    media: MediaSnapshot,
    artwork: ImageBitmap?,
    accent: Color,
    audioFrame: AudioReactiveFrame,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenOutput: () -> Unit
) {
    val palette = remember(accent) { apocalypsePalette(accent) }
    val livePositionMs by produceState(
        initialValue = media.positionMs.coerceAtLeast(0L),
        media.positionMs,
        media.positionUpdateTimeMs,
        media.playbackSpeed,
        media.isPlaying,
        media.durationMs
    ) {
        if (media.isPlaying && media.durationMs > 0L) {
            while (true) {
                value = estimatePlaybackPositionMs(
                    positionMs = media.positionMs,
                    positionUpdateTimeMs = media.positionUpdateTimeMs,
                    nowElapsedRealtimeMs = SystemClock.elapsedRealtime(),
                    playbackSpeed = media.playbackSpeed,
                    durationMs = media.durationMs
                )
                delay(180L)
            }
        } else {
            value = media.positionMs.coerceAtLeast(0L)
        }
    }
    val timedLyrics = remember(media.lyrics) { parseTimedLyrics(media.lyrics) }
    val plainLyrics = remember(media.lyrics) {
        if (timedLyrics.isEmpty()) media.lyrics.lines().map(String::trim).filter(String::isNotBlank)
        else emptyList()
    }
    val activeLyricIndex = timedLyrics.indexOfLast { it.timeMs <= livePositionMs }
    val repeatAction = media.repeatAction
    val shuffleAction = media.shuffleAction

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            PlaybackControl("⌄", enabled = true, onClick = onBack)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "NOW PLAYING",
                    color = palette.highlight,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp
                )
                Text(
                    text = media.sourceAppName.ifBlank { "MEDIA SESSION" }.uppercase(Locale.getDefault()),
                    color = palette.mutedText,
                    fontSize = 7.sp,
                    letterSpacing = 1.0.sp
                )
            }
            PlaybackControl("≡", enabled = true, onClick = onOpenQueue)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(252.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(palette.surface),
            contentAlignment = Alignment.Center
        ) {
            if (artwork != null) {
                Image(
                    bitmap = artwork,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = 0.26f; scaleX = 1.18f; scaleY = 1.18f },
                    contentScale = ContentScale.Crop
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                palette.accent.copy(alpha = 0.22f),
                                palette.background.copy(alpha = 0.68f),
                                palette.background.copy(alpha = 0.96f)
                            )
                        )
                    )
            )
            if (artwork != null) {
                Crossfade(
                    targetState = artwork,
                    animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                    label = "immersive-artwork-transition"
                ) { currentArtwork ->
                    Image(
                        bitmap = currentArtwork,
                        contentDescription = "Album artwork",
                        modifier = Modifier
                            .size(218.dp)
                            .shadow(18.dp, RoundedCornerShape(22.dp))
                            .clip(RoundedCornerShape(22.dp))
                            .border(1.dp, palette.highlight.copy(alpha = 0.42f), RoundedCornerShape(22.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
            } else {
                Box(
                    Modifier
                        .size(218.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            Brush.radialGradient(
                                listOf(palette.accent.copy(alpha = 0.34f), palette.surface, palette.background)
                            )
                        )
                        .border(1.dp, palette.highlight.copy(alpha = 0.38f), RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("♫", color = palette.highlight, fontSize = 54.sp, fontWeight = FontWeight.Light)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = media.title,
                    color = palette.primaryText,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 23.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = media.artist.ifBlank { "Unknown artist" },
                    color = palette.secondaryText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOf(media.album, media.sourceAppName).filter(String::isNotBlank).joinToString("  •  ")
                        .ifBlank { "ALBUM INFORMATION NOT PROVIDED" },
                    color = palette.mutedText,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            FavoriteAction(isFavorite, accent = palette.highlight, onClick = onFavoriteToggle)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.surface.copy(alpha = 0.92f))
                .border(0.8.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "LYRICS",
                    color = palette.highlight,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.35.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = when {
                        timedLyrics.isNotEmpty() -> "SYNCED"
                        plainLyrics.isNotEmpty() -> "UNSYNCED"
                        else -> "UNAVAILABLE"
                    },
                    color = palette.mutedText,
                    fontSize = 7.sp,
                    letterSpacing = 0.8.sp
                )
            }
            when {
                timedLyrics.isNotEmpty() -> {
                    val previous = timedLyrics.getOrNull(activeLyricIndex - 1)?.text.orEmpty()
                    val current = timedLyrics.getOrNull(activeLyricIndex)?.text.orEmpty()
                    val next = timedLyrics.getOrNull(activeLyricIndex + 1)?.text.orEmpty()
                    if (previous.isNotBlank()) {
                        Text(previous, color = palette.mutedText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        text = current.ifBlank { "♪" },
                        color = if (current.isBlank()) palette.mutedText else palette.primaryText,
                        fontSize = if (current.isBlank()) 15.sp else 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 23.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (next.isNotBlank()) {
                        Text(next, color = palette.secondaryText.copy(alpha = 0.76f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                plainLyrics.isNotEmpty() -> {
                    Text(
                        text = plainLyrics.take(5).joinToString("\n"),
                        color = palette.secondaryText,
                        fontSize = 12.sp,
                        lineHeight = 21.sp,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                else -> {
                    Text(
                        text = "Lyrics aren't available from this player.",
                        color = palette.secondaryText,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "StealthIsland shows lyrics only when the active media session supplies them.",
                        color = palette.mutedText,
                        fontSize = 9.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }

        PlaybackProgress(
            media = media,
            accent = palette.highlight,
            audioFrame = audioFrame,
            modifier = Modifier.fillMaxWidth(),
            seekEnabled = media.canSeek
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlaybackControl("‹‹", large = true, enabled = media.canSkipPrevious) { MediaBridge.skipPrevious() }
            PlaybackControl(
                if (media.isPlaying) "Ⅱ" else "▶",
                emphasized = true,
                accent = accent,
                large = true,
                enabled = media.canTogglePlayback
            ) { MediaBridge.togglePlayback() }
            PlaybackControl("››", large = true, enabled = media.canSkipNext) { MediaBridge.skipNext() }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ApocalypseActionChip(
                label = repeatAction?.title?.uppercase(Locale.getDefault())?.take(18) ?: "REPEAT UNAVAILABLE",
                accent = accent,
                enabled = repeatAction != null,
                modifier = Modifier.weight(1f)
            ) { repeatAction?.let { MediaBridge.sendCustomAction(it.actionId) } }
            ApocalypseActionChip(
                label = shuffleAction?.title?.uppercase(Locale.getDefault())?.take(18) ?: "SHUFFLE UNAVAILABLE",
                accent = accent,
                enabled = shuffleAction != null,
                modifier = Modifier.weight(1f)
            ) { shuffleAction?.let { MediaBridge.sendCustomAction(it.actionId) } }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ApocalypseActionChip("UP NEXT  •  ${media.queueItems.size}", accent, true, Modifier.weight(1f), onClick = onOpenQueue)
            ApocalypseActionChip("AUDIO OUTPUT", accent, true, Modifier.weight(1f), onClick = onOpenOutput)
        }
        Text(
            text = "APOCALYPSE  /  SONIC CANVAS",
            color = palette.mutedText,
            fontSize = 7.sp,
            letterSpacing = 1.2.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

private data class TimedLyric(val timeMs: Long, val text: String)

private fun parseTimedLyrics(raw: String): List<TimedLyric> {
    if (raw.isBlank()) return emptyList()
    // LRC permits multiple timestamps on one lyric line, e.g. [00:12.10][00:15.20]Words.
    val timestampPattern = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    return raw.lineSequence().flatMap { line ->
        val matches = timestampPattern.findAll(line).toList()
        if (matches.isEmpty()) return@flatMap emptyList()
        val lyricText = timestampPattern.replace(line, "").trim()
        if (lyricText.isBlank()) return@flatMap emptyList()
        matches.mapNotNull { match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val seconds = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            val fractionText = match.groupValues[3]
            val fractionMs = when (fractionText.length) {
                1 -> (fractionText.toLongOrNull() ?: 0L) * 100L
                2 -> (fractionText.toLongOrNull() ?: 0L) * 10L
                3 -> fractionText.toLongOrNull() ?: 0L
                else -> 0L
            }
            TimedLyric((minutes * 60L + seconds) * 1_000L + fractionMs, lyricText)
        }
    }.sortedBy { it.timeMs }.toList()
}

@Composable
private fun FavoriteAction(
    isFavorite: Boolean,
    accent: Color,
    size: Dp = 42.dp,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 560f),
        label = "favorite-press"
    )
    val shape = CircleShape
    val touchSize = if (size < 48.dp) 48.dp else size
    Box(
        modifier = Modifier
            .size(touchSize)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .clip(shape)
                .background(accent.copy(alpha = if (isFavorite) 0.22f else 0.08f))
                .border(0.8.dp, accent.copy(alpha = 0.38f), shape),
            contentAlignment = Alignment.Center
        ) {
            Crossfade(
                targetState = isFavorite,
                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                label = "favorite-glyph"
            ) { favorite ->
                Text(
                    text = if (favorite) "♥" else "♡",
                    color = accent,
                    fontSize = (size.value * 0.52f).sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun QueuePanelContent(
    media: MediaSnapshot,
    accent: Color,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit
) {
    val palette = remember(accent) { apocalypsePalette(accent) }
    val upcoming = media.queueItems.filterNot { it.isCurrent }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            PlaybackControl("‹", enabled = true, onClick = onBack)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("YOUR LISTENING SESSION", color = palette.highlight, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                Text("UP NEXT", color = palette.mutedText, fontSize = 7.sp, letterSpacing = 1.0.sp)
            }
            PlaybackControl("▶", enabled = true, onClick = onOpenPlayer)
        }
        Text(
            text = media.queueTitle.ifBlank { "Queue" },
            color = palette.primaryText,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(palette.surface)
                .border(0.8.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumArtwork(media.artwork?.asImageBitmap(), accent, 52.dp)
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("NOW PLAYING", color = palette.highlight, fontSize = 7.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(media.title, color = palette.primaryText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(media.artist, color = palette.secondaryText, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(if (media.isPlaying) "●" else "Ⅱ", color = accent, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("UP NEXT", color = palette.highlight, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Spacer(Modifier.weight(1f))
            Text("${upcoming.size} TRACKS", color = palette.mutedText, fontSize = 8.sp, letterSpacing = 0.8.sp)
        }
        ApocalypseActionChip(
            label = media.shuffleAction?.title?.uppercase(Locale.getDefault())?.take(18) ?: "SHUFFLE UNAVAILABLE",
            accent = accent,
            enabled = media.shuffleAction != null,
            modifier = Modifier.fillMaxWidth()
        ) { media.shuffleAction?.let { MediaBridge.sendCustomAction(it.actionId) } }
        if (media.queueItems.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .border(0.8.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text("THIS PLAYER HASN'T SHARED ITS QUEUE", color = palette.primaryText, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                Text("The track information is available, but the active media session hasn't exposed an Up Next list. Manage the queue in ${media.sourceAppName.ifBlank { "the playback app" }}.", color = palette.secondaryText, fontSize = 10.sp, lineHeight = 15.sp)
            }
        } else {
            upcoming.forEachIndexed { index, item ->
                QueueTrackRow(
                    item = item,
                    index = index + 1,
                    accent = accent,
                    canSelect = media.canSkipToQueueItem
                ) {
                    if (!item.isCurrent) MediaBridge.skipToQueueItem(item.queueId)
                }
            }
            Text(
                text = "Queue order is managed by the source player. Use its controls to reorder tracks.",
                color = palette.mutedText,
                fontSize = 8.sp,
                lineHeight = 12.sp
            )
        }
        ApocalypseActionChip("BACK TO PLAYER", accent, true, Modifier.fillMaxWidth(), onClick = onOpenPlayer)
    }
}

@Composable
private fun QueueTrackRow(item: MediaQueueItem, index: Int, accent: Color, canSelect: Boolean, onClick: () -> Unit) {
    val palette = remember(accent) { apocalypsePalette(accent) }
    val shape = RoundedCornerShape(15.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (item.isCurrent) accent.copy(alpha = 0.16f) else palette.surface.copy(alpha = 0.88f))
            .border(0.75.dp, accent.copy(alpha = if (item.isCurrent) 0.45f else 0.18f), shape)
            .clickable(
                enabled = canSelect && item.queueId >= 0L && !item.isCurrent,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(index.toString().padStart(2, '0'), color = palette.mutedText, fontSize = 8.sp, modifier = Modifier.width(24.dp))
        AlbumArtwork(item.artwork?.asImageBitmap(), accent, 42.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.title, color = palette.primaryText, fontSize = 11.sp, fontWeight = if (item.isCurrent) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.artist.ifBlank { "Artist unavailable" }, color = palette.secondaryText, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (item.isCurrent) {
            Text("PLAYING", color = palette.highlight, fontSize = 7.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
        } else {
            Text("⋮⋮", color = palette.mutedText.copy(alpha = 0.7f), fontSize = 13.sp)
        }
    }
}

@Composable
private fun AudioOutputPanel(accent: Color, onBack: () -> Unit) {
    val context = LocalContext.current
    val palette = remember(accent) { apocalypsePalette(accent) }
    val outputs = remember(context) {
        runCatching {
            val manager = context.getSystemService(AudioManager::class.java)
            manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.filter { it.isSink }
                ?.map { device ->
                    val name = device.productName?.toString()?.takeIf(String::isNotBlank)
                    val type = when (device.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
                        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
                        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headset"
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth audio"
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth headset"
                        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB audio"
                        AudioDeviceInfo.TYPE_HDMI -> "HDMI audio"
                        else -> "Audio device"
                    }
                    (name ?: type).trim()
                }
                ?.distinct()
                .orEmpty()
        }.getOrDefault(emptyList())
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            PlaybackControl("‹", enabled = true, onClick = onBack)
            Text("AUDIO OUTPUT", color = palette.highlight, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
            Spacer(Modifier.size(48.dp))
        }
        Text("Listen your way.", color = palette.primaryText, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
        Text("Available output devices detected by Android.", color = palette.secondaryText, fontSize = 11.sp)
        if (outputs.isEmpty()) {
            Text("Android hasn't reported an external output device.", color = palette.mutedText, fontSize = 10.sp)
        } else {
            outputs.forEach { name ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(palette.surface)
                        .border(0.75.dp, accent.copy(alpha = 0.24f), RoundedCornerShape(15.dp)).padding(13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("♫", color = palette.highlight, fontSize = 18.sp)
                    Spacer(Modifier.width(12.dp))
                    Text(name, color = palette.primaryText, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("AVAILABLE", color = palette.mutedText, fontSize = 7.sp, letterSpacing = 0.5.sp)
                }
            }
        }
        Text(
            "These are outputs Android currently detects, not a claim about the active route. Choose the media output from Quick Settings or open Sound settings below.",
            color = palette.mutedText,
            fontSize = 9.sp,
            lineHeight = 14.sp
        )
        ApocalypseActionChip("OPEN ANDROID SOUND SETTINGS", accent, true, Modifier.fillMaxWidth()) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}


@Composable
private fun MediaDetailCell(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF261B24).copy(alpha = 0.82f))
            .border(0.75.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            color = accent.copy(alpha = 0.76f),
            fontSize = 7.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.85.sp,
            maxLines = 1
        )
        Text(
            text = value,
            color = Color(0xFFF0E7E3),
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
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
        PlaybackControl("‹", enabled = media.canSkipPrevious) { MediaBridge.skipPrevious() }
        PlaybackControl(if (media.isPlaying) "Ⅱ" else "▶", enabled = media.canTogglePlayback) { MediaBridge.togglePlayback() }
        PlaybackControl("›", enabled = media.canSkipNext) { MediaBridge.skipNext() }
    }
}

@Composable
private fun PlaybackControl(
    label: String,
    emphasized: Boolean = false,
    accent: Color = Color(0xFFB7C7D9),
    large: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 600f),
        label = "playback-control-press"
    )
    val controlSize = when {
        large && emphasized -> 52.dp
        large -> 44.dp
        emphasized -> 30.dp
        else -> 27.dp
    }
    val touchSize = when {
        large && emphasized -> 64.dp
        large -> 56.dp
        else -> 48.dp
    }
    val labelSize = when {
        large && emphasized -> 20.sp
        large -> 18.sp
        emphasized -> 13.sp
        else -> 11.sp
    }
    Box(
        modifier = Modifier
            .size(touchSize)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(controlSize)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .clip(CircleShape)
                .background(
                    when {
                        emphasized -> accent.copy(
                            alpha = when {
                                !enabled -> 0.06f
                                pressed -> 0.30f
                                else -> 0.18f
                            }
                        )
                        large -> Color.White.copy(alpha = if (enabled && pressed) 0.09f else 0.045f)
                        else -> Color.Transparent
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = when {
                    !enabled -> Color(0xFF81757C)
                    emphasized -> Color.White
                    else -> Color(0xFFD8DDE4)
                },
                fontSize = labelSize,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun PlaybackMark(playing: Boolean, accent: Color, audioFrame: AudioReactiveFrame) {
    // A compact luminous audio orb replaces the old miniature equalizer bars.
    // Its radius and halo follow the live signal without introducing another visualizer motif.
    val targetEnergy = if (playing && audioFrame.hasSignal) {
        audioFrame.bands.average().toFloat().coerceIn(0f, 1f)
    } else 0f
    val energy by animateFloatAsState(
        targetValue = targetEnergy,
        animationSpec = tween(durationMillis = 105, easing = FastOutSlowInEasing),
        label = "audio-orb-energy"
    )
    Canvas(Modifier.size(20.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val pulse = energy * 2.2.dp.toPx()
        drawCircle(
            color = accent.copy(alpha = 0.10f + energy * 0.12f),
            radius = 8.dp.toPx() + pulse * 1.5f,
            center = center
        )
        drawCircle(
            color = accent.copy(alpha = if (playing) 0.42f else 0.18f),
            radius = 5.dp.toPx() + pulse,
            center = center,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
        )
        drawCircle(
            color = if (playing) accent else Color(0xFF747C87),
            radius = 2.2.dp.toPx() + pulse * 0.42f,
            center = center
        )
    }
}

@Composable
private fun PlaybackProgress(
    media: MediaSnapshot,
    accent: Color,
    audioFrame: AudioReactiveFrame,
    modifier: Modifier,
    seekEnabled: Boolean
) {
    val livePositionMs by produceState(
        initialValue = media.positionMs.coerceAtLeast(0L),
        media.positionMs,
        media.positionUpdateTimeMs,
        media.playbackSpeed,
        media.isPlaying,
        media.durationMs
    ) {
        if (media.isPlaying && media.durationMs > 0L) {
            while (true) {
                value = estimatePlaybackPositionMs(
                    positionMs = media.positionMs,
                    positionUpdateTimeMs = media.positionUpdateTimeMs,
                    nowElapsedRealtimeMs = SystemClock.elapsedRealtime(),
                    playbackSpeed = media.playbackSpeed,
                    durationMs = media.durationMs
                )
                delay(120L)
            }
        } else {
            value = media.positionMs.coerceAtLeast(0L)
        }
    }
    val fraction = if (media.durationMs > 0L) {
        (livePositionMs.toFloat() / media.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(durationMillis = 110, easing = LinearEasing),
        label = "apocalypse-playback-progress"
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = formatPlaybackTime(livePositionMs),
            color = Color(0xFF8995A3),
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(32.dp),
            maxLines = 1
        )
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(22.dp)
                .then(
                    if (seekEnabled && media.durationMs > 0L) {
                        Modifier.pointerInput(media.durationMs) {
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial
                                )
                                var latestX = down.position.x
                                var lastSeekAtMs = SystemClock.uptimeMillis()
                                fun seekAt(x: Float) {
                                    if (size.width <= 0) return
                                    val fraction = (x / size.width.toFloat()).coerceIn(0f, 1f)
                                    MediaBridge.seekTo((media.durationMs.toDouble() * fraction).toLong())
                                }
                                // Consume only a valid seek gesture. Disabled progress stays
                                // transparent to the parent so normal island taps still work.
                                down.consume()
                                seekAt(latestX)
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        change.consume()
                                        break
                                    }
                                    val nextX = change.position.x
                                    val now = SystemClock.uptimeMillis()
                                    if (abs(nextX - latestX) > 0.5f) {
                                        latestX = nextX
                                        // Avoid flooding MediaSession Binder calls while a finger moves.
                                        if (now - lastSeekAtMs >= 85L) {
                                            seekAt(latestX)
                                            lastSeekAtMs = now
                                        }
                                    }
                                    change.consume()
                                }
                                seekAt(latestX)
                            }
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            // One invariant rail for both playback states. The live waveform is a fine stroke
            // layered over the rail, never a filled block that changes the component silhouette.
            val trackHeight = 3.5.dp.toPx()
            val top = (size.height - trackHeight) / 2f
            val centerY = size.height / 2f
            val progressX = (size.width * animatedFraction).coerceIn(0f, size.width)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.12f),
                topLeft = Offset(0f, top),
                size = Size(size.width, trackHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight)
            )
            if (progressX > 0f) {
                drawRoundRect(
                    color = accent.copy(alpha = 0.46f),
                    topLeft = Offset(0f, top),
                    size = Size(progressX, trackHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight)
                )
            }

            if (audioFrame.hasSignal && audioFrame.waveform.size >= 3) {
                val samples = audioFrame.waveform
                val maxAmplitude = 3.4.dp.toPx()
                val baseAmplitude = 0.45.dp.toPx()
                val upperPath = androidx.compose.ui.graphics.Path()
                val lowerPath = androidx.compose.ui.graphics.Path()
                samples.forEachIndexed { index, sample ->
                    val x = size.width * index / (samples.size - 1).toFloat()
                    val amplitude = baseAmplitude + sample.coerceIn(0f, 1f) * maxAmplitude
                    val upperY = centerY - amplitude
                    val lowerY = centerY + amplitude
                    if (index == 0) {
                        upperPath.moveTo(x, upperY)
                        lowerPath.moveTo(x, lowerY)
                    } else {
                        val previousX = size.width * (index - 1) / (samples.size - 1).toFloat()
                        val previousSample = samples[index - 1].coerceIn(0f, 1f)
                        val previousAmplitude = baseAmplitude + previousSample * maxAmplitude
                        val middleX = (previousX + x) / 2f
                        upperPath.quadraticTo(previousX, centerY - previousAmplitude, middleX, (centerY - previousAmplitude + upperY) / 2f)
                        lowerPath.quadraticTo(previousX, centerY + previousAmplitude, middleX, (centerY + previousAmplitude + lowerY) / 2f)
                    }
                }
                val waveformBrush = Brush.horizontalGradient(
                    listOf(
                        accent.copy(alpha = 0.34f),
                        accent.copy(alpha = 0.84f),
                        Color(0xFFF3D9D8).copy(alpha = 0.92f),
                        accent.copy(alpha = 0.82f)
                    )
                )
                drawPath(
                    path = upperPath,
                    brush = waveformBrush,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 1.35.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round
                    ),
                    alpha = if (media.isPlaying) 0.88f else 0.66f
                )
                drawPath(
                    path = lowerPath,
                    brush = waveformBrush,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 1.05.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round
                    ),
                    alpha = if (media.isPlaying) 0.70f else 0.52f
                )
            } else {
                drawLine(
                    color = accent.copy(alpha = 0.34f),
                    start = Offset(0f, centerY),
                    end = Offset(size.width, centerY),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }

            // The seek thumb is present in both states and is always tied to the real position.
            val thumbCenter = Offset(progressX, centerY)
            drawCircle(
                color = accent.copy(alpha = if (media.isPlaying) 0.24f else 0.13f),
                radius = 7.dp.toPx(),
                center = thumbCenter
            )
            drawCircle(
                color = Color(0xFFF4E7E3),
                radius = 3.6.dp.toPx(),
                center = thumbCenter
            )
            drawCircle(
                color = accent,
                radius = 1.7.dp.toPx(),
                center = thumbCenter
            )
        }
        Text(
            text = formatPlaybackTime(media.durationMs),
            color = Color(0xFF8995A3),
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(32.dp),
            textAlign = TextAlign.End,
            maxLines = 1
        )
    }
}

private fun formatPlaybackTime(positionMs: Long): String {
    val totalSeconds = positionMs.coerceAtLeast(0L) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
}

@Composable
private fun SourceArtwork(bitmap: android.graphics.Bitmap?, accent: Color, size: Dp, iconScale: Float) {
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    AlbumArtwork(image, accent, size, iconScale)
}

@Composable
private fun AlbumArtwork(image: ImageBitmap?, accent: Color, size: Dp, iconScale: Float = 1f) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = iconScale
                scaleY = iconScale
            }
            .shadow(7.dp, shape)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.34f), Color(0xFF261822), Color(0xFF100D12))
                )
            )
            .border(0.8.dp, accent.copy(alpha = 0.52f), shape),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(
            targetState = image,
            animationSpec = tween(durationMillis = 300),
            label = "album-artwork-crossfade"
        ) { currentImage ->
            if (currentImage != null) {
                Image(
                    bitmap = currentImage,
                    contentDescription = "Album artwork",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                listOf(accent.copy(alpha = 0.26f), Color.Transparent)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "♫",
                        color = accent.copy(alpha = 0.90f),
                        fontSize = (size.value * 0.43f).sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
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
