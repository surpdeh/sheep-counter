package io.github.surpdeh.sheepcounter.capture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Display
import android.view.Surface
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoOutput
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.asFlow
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.FrameSource
import io.github.surpdeh.sheepcounter.counting.FrameTime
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
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

enum class CameraHealth { Working, Unavailable }

/** An upright picture from the camera. [sensorToFrame] says which part of the camera's sensor it shows. */
class CameraFrame(time: FrameTime, bitmap: Bitmap, internal val sensorToFrame: Matrix) : BitmapFrame(time, bitmap)

/**
 * The back camera, its frames, and the view that shows its picture. Use it on the main thread only.
 *
 * `onFrame` runs on [frameExecutor], which must run one task at a time. While `onFrame` is busy one more frame is made
 * ready for it, and the camera drops the rest, so frames never queue up.
 */
class LiveCamera(private val context: Context, private val frameExecutor: Executor) : FrameSource<CameraFrame>, VideoSource {
    private val preview = Preview.Builder().setResolutionSelector(fullPicture()).build()
        .apply { surfaceProvider = HiddenSurfaceProvider }
    private val analysis = ImageAnalysis.Builder()
        .setResolutionSelector(fullPicture(FrameSize))
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
        .build()
    private val displays = context.getSystemService(DisplayManager::class.java)
    private var shownIn: PreviewView? = null

    /** Makes frames ready, so that `onFrame` does not have to wait for that. Its thread ends when it has no work. */
    private val copier = ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
    private var delivery: Delivery<CameraFrame>? = null

    /** Held while bound, so that a cancelled run cannot unbind the camera after the next run has bound it. */
    private val binding = Mutex()

    /** Adds a use case to the camera while it is bound. */
    private var bind: ((UseCase) -> Unit)? = null
    private var unbind: ((UseCase) -> Unit)? = null
    private var video: Video? = null

    @Volatile
    private var lastFrame: FrameTime? = null

    /**
     * Runs the camera while collected and [owner] is started.
     * It recovers by itself when another app lets go of the camera. After any other failure, collect again.
     */
    fun run(owner: LifecycleOwner): Flow<CameraHealth> = flow {
        val provider = ProcessCameraProvider.awaitInstance(context)
        binding.withLock {
            // Turning the phone from one side to the other does not restart the activity, so listen for it.
            val rotation = RotationListener()
            displays.registerDisplayListener(rotation, null)
            try {
                rotation.onDisplayChanged(Display.DEFAULT_DISPLAY)
                val camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                bind = { provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, it) }
                unbind = { provider.unbind(it) }
                emitAll(camera.cameraInfo.cameraState.asFlow().toHealth())
            } finally {
                stopVideo()
                bind = null
                unbind = null
                provider.unbind(preview, analysis)
                displays.unregisterDisplayListener(rotation)
            }
        }
    }.catch {
        if (it !is Exception) throw it
        Log.w("LiveCamera", "Could not start the camera", it)
        emit(CameraHealth.Unavailable)
    }

    override fun start(onFrame: (CameraFrame) -> Unit) {
        stop()
        val delivery = Delivery(frameExecutor, onFrame).also { delivery = it }
        analysis.setAnalyzer(copier) { image ->
            // The camera picks the next frame when this one closes, so close it only once onFrame can take it.
            image.use { delivery.give(it.toFrame()) }
        }
    }

    override fun stop() {
        analysis.clearAnalyzer()
        delivery?.stop()
        delivery = null
    }

    private fun ImageProxy.toFrame(): CameraFrame {
        // CameraX can turn the picture itself, but then CameraX 1.7.0 combines sensorToBufferTransformMatrix
        // in the wrong order, and it only fits a sensor of the same size as the frame.
        lastFrame = FrameTime(imageInfo.timestamp)
        val turn = turnUpright(Size(width, height), imageInfo.rotationDegrees)
        val sensorToFrame = Matrix(imageInfo.sensorToBufferTransformMatrix).apply { postConcat(turn) }
        return CameraFrame(FrameTime(imageInfo.timestamp), toBitmap().turned(imageInfo.rotationDegrees), sensorToFrame)
    }

    /**
     * Moves [box] from fractions of [frame] to fractions of the view that shows the picture.
     * Null when the view does not show any of it, or no view shows the picture yet.
     */
    fun boxInView(frame: CameraFrame, box: BoundingBox): BoundingBox? {
        val view = shownIn ?: return null
        val sensorToView = view.sensorToViewTransform ?: return null
        return box.moved(Size(frame.width, frame.height), frame.sensorToFrame, Size(view.width, view.height), sensorToView)
    }

    override fun startVideo(file: File, listener: VideoListener) {
        check(video == null) { "Already recording" }
        val video = Video(file, listener).also { video = it }
        try {
            // The camera restarts its streams for this, which takes a moment. It is bound only while recording, because
            // it would cost speed and heat all the time.
            checkNotNull(bind) { "The camera is away" }(video.useCase)
        } catch (e: RuntimeException) {
            video.end(e)
        }
    }

    override fun stopVideo() {
        video?.stop()
    }

    private inner class Video(private val file: File, private val listener: VideoListener) {
        private var encoder: VideoFile? = null
        private var hasEnded = false

        // CameraX picks a size for its own Recorder only, so the size has to be set through a call that is meant for it.
        // Its Recorder does not tell when a video starts, which the data file needs.
        @SuppressLint("RestrictedApi")
        val useCase: UseCase = VideoCapture.Builder(VideoOutput(::provideSurface)).setResolutionSelector(fullPicture(VideoSize)).build()

        private fun provideSurface(request: SurfaceRequest) {
            // A second request means that the camera has restarted, and the file cannot go on.
            if (encoder != null || hasEnded) {
                request.willNotProvideSurface()
                return stop()
            }
            request.setTransformationInfoListener(context.mainExecutor) { info ->
                if (encoder != null || hasEnded) return@setTransformationInfoListener
                try {
                    val encoder = VideoFile(file, request.resolution, info.rotationDegrees, ::onFirstFrame) { error ->
                        context.mainExecutor.execute { end(error) }
                    }
                    this.encoder = encoder
                    request.provideSurface(encoder.surface, context.mainExecutor) { encoder.finish() }
                } catch (e: IOException) {
                    request.willNotProvideSurface()
                    end(e)
                }
            }
        }

        private fun onFirstFrame(nanos: Long) {
            val asleep = SystemClock.elapsedRealtimeNanos() - System.nanoTime()
            val time = lastFrame?.let { onFrameTimeline(nanos, it, asleep) } ?: FrameTime(nanos)
            Log.i("LiveCamera", "Video starts at $nanos, or ${time.nanos} as a frame. Last frame ${lastFrame?.nanos}, asleep $asleep")
            context.mainExecutor.execute { listener.onStarted(time) }
        }

        /** The encoder finishes the file once the camera has let go of its surface. */
        fun stop() {
            unbind?.invoke(useCase)
            if (encoder == null) end(null)
        }

        fun end(error: Exception?) {
            if (hasEnded) return
            hasEnded = true
            if (video === this) video = null
            unbind?.invoke(useCase)
            listener.onEnded(error)
        }
    }

    private inner class RotationListener : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) analysis.targetRotation = displays.getDisplay(displayId).rotation
        }

        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit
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

/** Enough for a model that takes 640 pixels, with little to copy. */
private val FrameSize = Size(1280, 960)

/** Shows the same part of the sensor as the frames, so that boxes lie on the same animals. */
private val VideoSize = Size(1440, 1080)

/** 4:3 is the shape of the whole sensor, so nothing is cut off. */
private fun fullPicture(size: Size? = null) = ResolutionSelector.Builder()
    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
    .apply {
        if (size != null) {
            setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
        }
    }
    .build()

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
