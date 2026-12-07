package com.contrivances.guardshield

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.WindowManager

/**
 * Opens briefly over the lock screen (invisible), takes ONE photo with the front camera,
 * saves it for TrackService to upload, and closes. Being on screen also lets Android start
 * the location tracking service.
 */
class CaptureActivity : Activity() {
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var texture: SurfaceTexture? = null
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true); setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }

        // we are on screen now, so Android lets us start the tracking service
        try { TrackService.start(applicationContext, theft = true) } catch (e: Exception) { Shield.log("service start failed: ${e.message}") }

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { Shield.log("no camera permission"); finishSoon(); return }
        thread = HandlerThread("shield-cam").also { it.start() }
        handler = Handler(thread!!.looper)
        handler!!.postDelayed({ finishSoon() }, 9000)   // never hang over the lock screen
        try { openFront() } catch (e: Exception) { Shield.log("camera failed: ${e.message}"); finishSoon() }
    }

    private fun openFront() {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT }
            ?: cm.cameraIdList.firstOrNull() ?: run { finishSoon(); return }
        val ch = cm.getCameraCharacteristics(id)
        val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.JPEG) ?: arrayOf(Size(640, 480))
        val size = sizes.filter { it.width <= 1600 }.maxByOrNull { it.width * it.height } ?: sizes.minByOrNull { it.width * it.height }!!
        val orientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270

        reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2).apply {
            setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val buf = img.planes[0].buffer; val bytes = ByteArray(buf.remaining()); buf.get(bytes)
                    Shield.pendingPhoto(this@CaptureActivity).writeBytes(bytes)
                    Shield.log("photo saved (${bytes.size / 1024} KB)")
                    TrackService.kick(applicationContext)
                } finally { img.close(); finishSoon() }
            }, handler)
        }
        texture = SurfaceTexture(11).apply { setDefaultBufferSize(640, 480) }
        val preview = Surface(texture)

        @Suppress("MissingPermission")
        cm.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(cam: CameraDevice) {
                camera = cam
                @Suppress("DEPRECATION")
                cam.createCaptureSession(listOf(preview, reader!!.surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session = s
                        try {
                            // run the preview for a moment so exposure adjusts (dark rooms), then take the photo
                            val pre = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(preview); set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                            }
                            s.setRepeatingRequest(pre.build(), null, handler)
                            handler?.postDelayed({
                                try {
                                    val still = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                        addTarget(reader!!.surface)
                                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                        set(CaptureRequest.JPEG_ORIENTATION, orientation)
                                        set(CaptureRequest.JPEG_QUALITY, 80.toByte())
                                    }
                                    s.capture(still.build(), null, handler)
                                } catch (e: Exception) { Shield.log("capture failed: ${e.message}"); finishSoon() }
                            }, 1200)
                        } catch (e: Exception) { Shield.log("preview failed: ${e.message}"); finishSoon() }
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) { finishSoon() }
                }, handler)
            }
            override fun onDisconnected(cam: CameraDevice) { cam.close(); finishSoon() }
            override fun onError(cam: CameraDevice, error: Int) { cam.close(); finishSoon() }
        }, handler)
    }

    private fun finishSoon() {
        if (done) return
        done = true
        runOnUiThread {
            try { session?.close() } catch (_: Exception) {}
            try { camera?.close() } catch (_: Exception) {}
            try { reader?.close() } catch (_: Exception) {}
            try { texture?.release() } catch (_: Exception) {}
            thread?.quitSafely()
            finish()
            overridePendingTransition(0, 0)
        }
    }
}
