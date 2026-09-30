package systems.montara.flightpointer.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import systems.montara.flightpointer.R
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * The live camera image the whole app is drawn on top of.
 *
 * Two decisions worth knowing about.
 *
 * **Scale type is FIT_CENTER, not FILL_CENTER.** Filling the screen looks better
 * and would be a lie: the engine hands over positions normalised against the
 * *whole preview surface*, so cropping that surface to fit a tall phone screen
 * would shift every bubble inwards by the crop factor — tens of degrees of sky
 * at the edges. Fitting shows the entire surface, which makes the normalised
 * coordinates land exactly where the aircraft is. The letterbox that leaves top
 * and bottom is used on purpose, for the chrome.
 *
 * **The displayed aspect ratio is reported back out.** Whoever draws bubbles
 * needs the rectangle the image actually occupies, and that depends on the
 * resolution CameraX picked, which is not known until the use case is bound. It
 * is published into [displayedAspectRatio] (width / height, as displayed) rather
 * than assumed.
 *
 * **A second, tiny stream is read for brightness.** The marks drawn over each
 * aircraft pick their colours from how bright the image is behind them, so an
 * [ImageAnalysis] use case feeds a coarse [LuminanceGrid] into [luminance] a
 * few times a second. It uses CameraX's default analysis resolution, which is
 * 4:3 like the default preview, so both streams see the same frame and
 * normalised coordinates mean the same place in each. If the analysis stream
 * cannot be bound alongside the preview the app carries on without it, and the
 * marks fall back to their dark-background colours.
 *
 * Lifecycle is [ProcessCameraProvider.bindToLifecycle]'s job: it stops the
 * camera when the owner stops and restarts it on resume. All this adds is
 * unbinding when the composable leaves, so a screen change does not leave the
 * sensor held open.
 *
 * The camera permission is *not* requested here — this composable is only ever
 * shown once the state says the permission is in hand.
 */
@Composable
internal fun CameraLayer(
    displayedAspectRatio: MutableState<Float?>,
    modifier: Modifier = Modifier,
    luminance: MutableState<LuminanceGrid?>? = null,
) {
    val description = stringResource(R.string.cd_camera_preview)

    // @Preview has no camera service. The stand-in is deliberately the worst
    // case rather than a neutral grey: blown-out sky at the top, dark ground at
    // the bottom, so a preview shows whether the text survives both.
    if (LocalInspectionMode.current) {
        Box(
            modifier
                .fillMaxSize()
                .background(PREVIEW_SKY)
                .semantics { contentDescription = description },
        )
        return
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var failedToStart by remember { mutableStateOf(false) }
    val previewView = remember {
        PreviewView(context).apply {
            // TextureView rather than SurfaceView: the whole point of this screen
            // is Compose content composited over the image, and a TextureView is
            // an ordinary view in the hierarchy rather than a separate surface
            // punched through the window.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    // Bind and unbind with the lifecycle explicitly, rather than binding once and
    // trusting the camera to reattach itself.
    //
    // Leaving the app and coming back froze the preview on its last frame. A
    // Preview use case bound once holds on to a surface that does not survive the
    // window going away, so on return the camera was live and painting into
    // nothing. `repeatOnLifecycle` tears this block down at ON_STOP and runs it
    // again at ON_START, so every return builds a fresh use case and hands it a
    // fresh surface.
    LaunchedEffect(previewView, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val provider = cameraProvider(context)
            val preview = Preview.Builder().build()
            preview.surfaceProvider = previewView.surfaceProvider

            val analysis = luminance?.let { target -> brightnessAnalysis(context, target) }

            val camera = provider?.let { cameras ->
                runCatching {
                    cameras.unbindAll()
                    if (analysis != null) {
                        cameras.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    } else {
                        cameras.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                    }
                }.recoverCatching {
                    // Never trade the camera image for a colour refinement.
                    cameras.unbindAll()
                    cameras.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                }.getOrNull()
            }

            if (camera == null) {
                failedToStart = true
            } else {
                failedToStart = false
                // Only ever set to a real measurement. Clearing it on the way out
                // would drop the field of view every time the phone is pocketed,
                // and the shape of the preview does not change between visits.
                preview.displayedAspectRatio()?.let { displayedAspectRatio.value = it }
            }

            try {
                awaitCancellation()
            } finally {
                provider?.unbindAll()
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize().semantics { contentDescription = description },
        )
        if (failedToStart) {
            MessageSheet(
                title = stringResource(R.string.camera_unavailable_title),
                body = stringResource(R.string.camera_unavailable_body),
                accent = Instrument.Alert,
            )
        }
    }
}

/**
 * A luma-only analysis stream that publishes a smoothed [LuminanceGrid] into
 * [target] at most every [BRIGHTNESS_INTERVAL_MS]. Every frame is closed,
 * sampled or not: an unclosed frame stalls the stream for good.
 */
private fun brightnessAnalysis(
    context: android.content.Context,
    target: MutableState<LuminanceGrid?>,
): ImageAnalysis {
    val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()
    val main = ContextCompat.getMainExecutor(context)
    var lastAt = 0L
    analysis.setAnalyzer(ANALYSIS_EXECUTOR) { image ->
        image.use {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastAt < BRIGHTNESS_INTERVAL_MS) return@use
            lastAt = now
            val plane = it.planes.firstOrNull() ?: return@use
            val grid = LuminanceGrid.fromLuma(
                luma = plane.buffer,
                width = it.width,
                height = it.height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
                rotationDegrees = it.imageInfo.rotationDegrees,
            )
            // Compose state is written on the main thread, where it is read.
            main.execute { target.value = grid.smoothedWith(target.value) }
        }
    }
    return analysis
}

/**
 * One background thread for brightness sampling, for the life of the process.
 * Frames are small and the work is a few thousand byte reads, so a single thread
 * with only the latest frame queued never falls behind. Never shut down: a use
 * case still bound to a shut-down executor throws on the camera's own thread.
 */
private val ANALYSIS_EXECUTOR by lazy { Executors.newSingleThreadExecutor() }

/** Four times a second: faster than a phone swings from sky to rooftop, slower than it matters. */
private const val BRIGHTNESS_INTERVAL_MS: Long = 250L

/** The process-wide camera provider, or null if this device will not give us one. */
private suspend fun cameraProvider(context: android.content.Context): ProcessCameraProvider? =
    suspendCancellableCoroutine { continuation ->
        val pending = ProcessCameraProvider.getInstance(context)
        pending.addListener(
            { continuation.resume(runCatching { pending.get() }.getOrNull()) },
            ContextCompat.getMainExecutor(context),
        )
    }

/**
 * Width over height of the image as the user sees it.
 *
 * The camera sensor is mounted landscape whatever way the phone is held, so a
 * quarter-turn in [androidx.camera.core.ResolutionInfo.getRotationDegrees] means
 * the stream's own width and height arrive the other way round.
 */
private fun Preview.displayedAspectRatio(): Float? {
    val info = resolutionInfo ?: return null
    val size = info.resolution
    if (size.width <= 0 || size.height <= 0) return null
    val quarterTurned = info.rotationDegrees % 180 != 0
    return if (quarterTurned) {
        size.height.toFloat() / size.width.toFloat()
    } else {
        size.width.toFloat() / size.height.toFloat()
    }
}

/** Stand-in for the live image in `@Preview`: bright sky over dark ground. */
private val PREVIEW_SKY: Brush = Brush.verticalGradient(
    0.0f to Color(0xFFE8F4FB),
    0.42f to Color(0xFFAFD6EE),
    0.60f to Color(0xFF7FB6D6),
    0.67f to Color(0xFF3F4A42),
    1.0f to Color(0xFF15181A),
)
