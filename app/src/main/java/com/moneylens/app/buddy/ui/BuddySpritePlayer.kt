package com.moneylens.app.buddy.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.moneylens.app.buddy.BuddyAnimationCatalog
import com.moneylens.app.buddy.BuddyEvent
import com.moneylens.app.buddy.BuddyFrameRepository
import com.moneylens.app.buddy.BuddyFxLayer
import com.moneylens.app.buddy.BuddyFxSpec
import com.moneylens.app.buddy.BuddyStateController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

/**
 * Renders MoneyLens Buddy V2 using a single Compose Canvas.
 * - Preserves 512x512 aspect ratio and anchor [256, 470].
 * - Never decodes PNGs on the main thread.
 * - Never renders two overlapping character poses simultaneously (uses single-sprite fade-through).
 * - Hides mascot completely if both the current frame and Master V2 fail to load.
 */
@Composable
fun BuddySpritePlayer(
    catalog: BuddyAnimationCatalog,
    repository: BuddyFrameRepository,
    controller: BuddyStateController,
    displaySize: Dp = 128.dp,
    modifier: Modifier = Modifier
) {
    val isVisible by remember(controller) {
        controller.state.map { it.isVisible }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.isVisible)
    val isPaused by remember(controller) {
        controller.state.map { it.isPaused }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.isPaused)
    val clipId by remember(controller) {
        controller.state.map { it.clipId }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.clipId)
    val frameId by remember(controller) {
        controller.state.map { it.frameId }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.frameId)
    val activeFx by remember(controller) {
        controller.state.map { it.activeFx }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.activeFx)
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val targetSizePx = with(density) { displaySize.roundToPx() }.coerceIn(64, 512)

    // Lifecycle pause/resume integration
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.dispatch(BuddyEvent.AppLifecycleChanged(true))
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> controller.dispatch(BuddyEvent.AppLifecycleChanged(false))
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Cancel preloading the previous clip when playback changes.
    LaunchedEffect(clipId, targetSizePx) {
        val clip = catalog.resolveClip(clipId) ?: return@LaunchedEffect
        repository.loadCharacterFrame(catalog.masterFrameId, targetSizePx)
        for (id in clip.frames) repository.loadCharacterFrame(id, targetSizePx)
        for (effect in catalog.fxForClip(clipId)) {
            for (index in effect.frames.indices) repository.loadFxFrame(effect, index)
        }
    }

    // Monotonic frame clock loop (paused when app is backgrounded or mascot hidden)
    LaunchedEffect(isPaused, isVisible) {
        if (isPaused || !isVisible) return@LaunchedEffect
        while (isActive) {
            withFrameNanos { frameTimeNanos ->
                controller.onFrameTick(frameTimeNanos)
            }
        }
    }

    // Resolve current character bitmap asynchronously off main thread
    var currentBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(frameId, targetSizePx) {
        val cached = repository.getCachedCharacterFrame(frameId, targetSizePx)
        if (cached != null) {
            currentBitmap = cached
        } else {
            val loaded = repository.loadCharacterFrame(frameId, targetSizePx)
            if (loaded != null) {
                currentBitmap = loaded
            } else {
                // Fallback to Master V2; if even Master fails, hide mascot
                currentBitmap = repository.loadCharacterFrame(catalog.masterFrameId, targetSizePx)
            }
        }
    }

    // Resolve active FX bitmaps off main thread
    var fxBitmaps by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    LaunchedEffect(activeFx) {
        if (activeFx.isEmpty()) {
            if (fxBitmaps.isNotEmpty()) fxBitmaps = emptyMap()
            return@LaunchedEffect
        }
        val updated = buildMap<String, Bitmap> {
            for (fxState in activeFx) {
                val key = "${fxState.spec.id}:${fxState.frameIndex}"
                val bmp = repository.getCachedFxFrame(fxState.spec, fxState.frameIndex)
                    ?: repository.loadFxFrame(fxState.spec, fxState.frameIndex)
                if (bmp != null) {
                    put(key, bmp)
                }
            }
        }
        fxBitmaps = updated
    }

    if (!isVisible) return

    // Prefer the requested cached frame immediately, including during fast playback.
    val charBitmap = repository.getCachedCharacterFrame(frameId, targetSizePx)
        ?: currentBitmap ?: repository.getCachedMasterFrame(targetSizePx) ?: return
    val characterImage = remember(charBitmap) { charBitmap.asImageBitmap() }
    val effectImages = remember(fxBitmaps) { fxBitmaps.mapValues { (_, bitmap) -> bitmap.asImageBitmap() } }

    Box(modifier = modifier.size(displaySize)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val snapshot = controller.state.value
            val canvasSide = size.minDimension
            val scale = canvasSide / catalog.canvasWidth.toFloat()

            // Anchor alignment: [256, 470] mapped to bottom-center of display box
            val anchorOffsetX = (size.width / 2f) - (catalog.anchorX * scale)
            val anchorOffsetY = (size.height * (catalog.anchorY.toFloat() / catalog.canvasHeight.toFloat())) -
                (catalog.anchorY * scale)

            // 1. Back FX layer
            for (fxState in snapshot.activeFx) {
                if (fxState.spec.layer == BuddyFxLayer.BACK) {
                    val image = effectImages["${fxState.spec.id}:${fxState.frameIndex}"] ?: continue
                    drawFxBitmap(image, fxState.spec, scale, anchorOffsetX, anchorOffsetY)
                }
            }

            // 2. Single character sprite (never two overlapping character poses)
            val charSidePx = (catalog.canvasWidth * scale).roundToInt().coerceAtLeast(1)
            val charOffset = IntOffset(anchorOffsetX.roundToInt(), anchorOffsetY.roundToInt())
            drawImage(
                image = characterImage,
                dstOffset = charOffset,
                dstSize = IntSize(charSidePx, charSidePx),
                alpha = snapshot.fadeAlpha.coerceIn(0f, 1f)
            )

            // 3. Front FX layer
            for (fxState in snapshot.activeFx) {
                if (fxState.spec.layer == BuddyFxLayer.FRONT) {
                    val image = effectImages["${fxState.spec.id}:${fxState.frameIndex}"] ?: continue
                    drawFxBitmap(image, fxState.spec, scale, anchorOffsetX, anchorOffsetY)
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFxBitmap(
    image: ImageBitmap,
    spec: BuddyFxSpec,
    scale: Float,
    anchorOffsetX: Float,
    anchorOffsetY: Float
) {
    val dstX = (anchorOffsetX + spec.topLeftX * scale).roundToInt()
    val dstY = (anchorOffsetY + spec.topLeftY * scale).roundToInt()
    val dstW = (spec.renderWidth * scale).roundToInt().coerceAtLeast(1)
    val dstH = (spec.renderHeight * scale).roundToInt().coerceAtLeast(1)
    drawImage(
        image = image,
        dstOffset = IntOffset(dstX, dstY),
        dstSize = IntSize(dstW, dstH)
    )
}
