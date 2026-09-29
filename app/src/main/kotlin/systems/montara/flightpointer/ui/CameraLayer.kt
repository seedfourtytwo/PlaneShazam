package systems.montara.flightpointer.ui

import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import systems.montara.flightpointer.R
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
 * Lifecycle is [ProcessCameraProvider.bindToLifecycle]'s job: it stops the
 * camera when the owner stops and restarts it on resume. All this adds is
 * unbinding when the composable leaves, so a screen change does not leave the
 * sensor held open.
 *
 * The camera permission is *not* requested here — this composable is only ever
 * shown once the state says the permission is in hand.
 *
 * **Zoom is asked for, then reported as applied.** [zoomRequest] is clamped to
 * between the lens's own view and [MAX_ZOOM], and [onZoomApplied] hears the
 * ratio the camera actually settled on — that, not the request, is what the
 * bubbles must be projected with. Below 1 is refused on purpose: on a phone
 * with an ultrawide it would switch lens, and the field of view the projection
 * is built on would no longer describe the image.
 */
@Composable
internal fun CameraLayer(
    displayedAspectRatio: MutableState<Float?>,
    modifier: Modifier = Modifier,
    zoomRequest: Float = 1f,
    onZoomApplied: (Float) -> Unit = {},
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
    var camera by remember { mutableStateOf<Camera?>(null) }
    val reportZoom by rememberUpdatedState(onZoomApplied)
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

            val bound = provider?.let {
                runCatching {
                    it.unbindAll()
                    it.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                    )
                }.getOrNull()
            }

            camera = bound
            if (bound == null) {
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
                camera = null
                provider?.unbindAll()
            }
        }
    }

    // Keyed on the camera as well as the request: every return from the
    // background binds a new camera at 1x, and the user's zoom has to follow.
    LaunchedEffect(camera, zoomRequest) {
        val bound = camera ?: return@LaunchedEffect
        val ceiling = minOf(MAX_ZOOM, bound.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f)
        bound.cameraControl.setZoomRatio(zoomRequest.coerceIn(1f, ceiling.coerceAtLeast(1f)))
    }

    DisposableEffect(camera, lifecycleOwner) {
        val bound = camera ?: return@DisposableEffect onDispose {}
        val observer = Observer<ZoomState> { reportZoom(it.zoomRatio) }
        bound.cameraInfo.zoomState.observe(lifecycleOwner, observer)
        onDispose { bound.cameraInfo.zoomState.removeObserver(observer) }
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
 * The most digital zoom offered. The Pixel 9 has no telephoto, so zoom is a crop
 * of the main camera: past about 3x it only enlarges blur, and the compass's few
 * degrees of error start to carry a bubble visibly off its aircraft.
 */
internal const val MAX_ZOOM: Float = 3f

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
