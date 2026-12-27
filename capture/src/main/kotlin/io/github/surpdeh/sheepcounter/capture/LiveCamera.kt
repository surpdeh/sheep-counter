package io.github.surpdeh.sheepcounter.capture

import android.content.Context
import android.graphics.SurfaceTexture
import android.util.Log
import android.view.Surface
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.asFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.seconds

enum class CameraHealth { Working, Unavailable }

/** The back camera and the view that shows its picture. Use it on the main thread only. */
class LiveCamera(private val context: Context) {
    private val preview = Preview.Builder().build().apply { surfaceProvider = HiddenSurfaceProvider }
    private var shownIn: View? = null

    /** Held while bound, so that a cancelled run cannot unbind the camera after the next run has bound it. */
    private val binding = Mutex()

    /**
     * Runs the camera while collected and [owner] is started.
     * It recovers by itself when another app lets go of the camera. After any other failure, collect again.
     */
    fun run(owner: LifecycleOwner): Flow<CameraHealth> = flow {
        val provider = ProcessCameraProvider.awaitInstance(context)
        binding.withLock {
            try {
                val camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                emitAll(camera.cameraInfo.cameraState.asFlow().toHealth())
            } finally {
                provider.unbind(preview)
            }
        }
    }.catch {
        if (it !is Exception) throw it
        Log.w("LiveCamera", "Could not start the camera", it)
        emit(CameraHealth.Unavailable)
    }

    /** Shows the picture in a new view, cropped to fill it. Give the view to [detachView] when it goes. */
    fun attachView(context: Context): View {
        val view = PreviewView(context)
        view.scaleType = PreviewView.ScaleType.FILL_CENTER
        preview.surfaceProvider = view.surfaceProvider
        shownIn = view
        return view
    }

    fun detachView(view: View) {
        // When the layout changes, the next view can be attached before this one goes.
        if (shownIn !== view) return
        shownIn = null
        preview.surfaceProvider = HiddenSurfaceProvider
    }
}

/** CameraX only reports an open camera once it has a surface to fill, so recovery needs one while no view is shown. */
private val HiddenSurfaceProvider = Preview.SurfaceProvider { request ->
    val texture = SurfaceTexture(false)
    texture.setDefaultBufferSize(request.resolution.width, request.resolution.height)
    val surface = Surface(texture)
    request.provideSurface(surface, Runnable::run) {
        surface.release()
        texture.release()
    }
}

private val CameraState.isCritical get() = error?.type == CameraState.ErrorType.CRITICAL

/** What the state says about the camera, or null when it says nothing new. */
private val CameraState.health: CameraHealth?
    get() = when {
        isCritical || type == CameraState.Type.PENDING_OPEN -> CameraHealth.Unavailable
        // On Android 10 to 12L CameraX retries for up to 30 minutes in this state before it reports PENDING_OPEN.
        type == CameraState.Type.OPENING && error != null -> CameraHealth.Unavailable
        type == CameraState.Type.OPEN -> CameraHealth.Working
        else -> null
    }

@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<CameraState>.toHealth(): Flow<CameraHealth> =
    distinctUntilChanged { old, new -> old.health == new.health && old.isCritical == new.isCritical }
        .transformLatest { state ->
            val health = state.health ?: return@transformLatest
            // Another app can take a moment to let go of the camera.
            if (health == CameraHealth.Unavailable && !state.isCritical) delay(1.seconds)
            emit(health)
        }
