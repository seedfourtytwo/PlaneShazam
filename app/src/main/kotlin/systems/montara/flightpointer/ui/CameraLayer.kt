package systems.montara.flightpointer.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import systems.montara.flightpointer.R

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
 */
@Composable
internal fun CameraLayer(
    displayedAspectRatio: MutableState<Float?>,
    modifier: Modifier = Modifier,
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

    DisposableEffect(previewView, lifecycleOwner) {
        var disposed = false
        var bound: ProcessCameraProvider? = null
        val pending = ProcessCameraProvider.getInstance(context)
        pending.addListener(
            {
                if (!disposed) {
                    val provider = runCatching { pending.get() }.getOrNull()
                    val preview = Preview.Builder().build()
                    preview.surfaceProvider = previewView.surfaceProvider
                    val camera = provider?.let {
                        runCatching {
                            it.unbindAll()
                            it.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                            )
                        }.getOrNull()
                    }
                    if (camera == null) {
                        failedToStart = true
                    } else {
                        bound = provider
                        displayedAspectRatio.value = preview.displayedAspectRatio()
                    }
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            disposed = true
            bound?.unbindAll()
            displayedAspectRatio.value = null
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
