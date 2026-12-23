package tech.mmarca.openwatch.features.watches.huawei

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Size
import android.view.Surface
import androidx.annotation.RequiresApi
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import tech.mmarca.openwatch.devices.huawei.HuaweiLog

/**
 * The phone's back camera for the band's remote shutter, on the platform camera API: a preview
 * on the screen's surface, and a picture taken when asked, saved to the gallery under
 * Pictures/OpenWatch, turned as the phone is held.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class BandCameraShooter(private val context: Context, private val onSaved: (Boolean) -> Unit) {

    private val log = HuaweiLog
    private val thread = HandlerThread("band-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var preview: Surface? = null
    private var sensorDegrees = 0

    /** The preview's size as the sensor gives it, landscape: the screen shows it turned upright. */
    var previewSize: Size = Size(DEFAULT_WIDTH, DEFAULT_HEIGHT)
        private set

    private val manager: CameraManager get() = context.getSystemService(CameraManager::class.java)

    /** Picks the back camera and its sizes; false where the phone has none. */
    fun prepare(): Boolean = runCatching {
        val id = backCamera() ?: return false
        val characteristics = manager.getCameraCharacteristics(id)
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return false
        sensorDegrees = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        previewSize = sizes.getOutputSizes(SurfaceTexture::class.java)
            .filter { it.width <= MAX_PREVIEW_WIDTH && it.height <= MAX_PREVIEW_HEIGHT }
            .maxByOrNull { it.width * it.height } ?: previewSize
        val picture = sizes.getOutputSizes(ImageFormat.JPEG).maxByOrNull { it.width * it.height } ?: return false
        reader = ImageReader.newInstance(picture.width, picture.height, ImageFormat.JPEG, 2).apply {
            setOnImageAvailableListener({ source -> source.acquireLatestImage()?.use { image -> save(image.planes[0].buffer.let { ByteArray(it.remaining()).also(it::get) }) } }, handler)
        }
        true
    }.getOrDefault(false)

    /** Opens the camera onto [texture]; the permission is the screen's to have asked for. */
    @SuppressLint("MissingPermission")
    fun open(texture: SurfaceTexture) {
        val id = backCamera() ?: return
        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        preview = Surface(texture)
        runCatching {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    startPreview(device)
                }

                override fun onDisconnected(device: CameraDevice) = device.close()

                override fun onError(device: CameraDevice, error: Int) {
                    log.log("camera error $error")
                    device.close()
                }
            }, handler)
        }.onFailure { log.log("camera not opened: ${it::class.simpleName}") }
    }

    /** Takes a picture, upright for a phone turned [displayDegrees] from its natural way up. */
    fun shoot(displayDegrees: Int) {
        val device = camera ?: return
        val target = reader?.surface ?: return
        runCatching {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(target)
                set(CaptureRequest.JPEG_ORIENTATION, (sensorDegrees - displayDegrees + FULL_TURN) % FULL_TURN)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            session?.capture(request.build(), null, handler)
        }.onFailure {
            log.log("picture not taken: ${it::class.simpleName}")
            onSaved(false)
        }
    }

    fun close() {
        runCatching { session?.close() }
        runCatching { camera?.close() }
        runCatching { reader?.close() }
        runCatching { preview?.release() }
        session = null
        camera = null
        thread.quitSafely()
    }

    @Suppress("DEPRECATION")
    private fun startPreview(device: CameraDevice) {
        val surface = preview ?: return
        val outputs = listOfNotNull(surface, reader?.surface)
        runCatching {
            device.createCaptureSession(outputs, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    session = configured
                    val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    }
                    runCatching { configured.setRepeatingRequest(request.build(), null, handler) }
                }

                override fun onConfigureFailed(failed: CameraCaptureSession) = log.log("camera preview not configured")
            }, handler)
        }.onFailure { log.log("camera preview not started: ${it::class.simpleName}") }
    }

    private fun backCamera(): String? = runCatching {
        manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: manager.cameraIdList.firstOrNull()
    }.getOrNull()

    /** Saves [jpeg] to the gallery, written whole before it is shown. */
    private fun save(jpeg: ByteArray) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "OpenWatch_${LocalDateTime.now().format(NAME_TIME)}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, ALBUM)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val saved = runCatching {
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
            resolver.openOutputStream(uri)?.use { it.write(jpeg) } ?: return@runCatching false
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            true
        }.getOrDefault(false)
        onSaved(saved)
    }

    private companion object {
        const val FULL_TURN = 360
        const val ALBUM = "Pictures/OpenWatch"
        const val DEFAULT_WIDTH = 1280
        const val DEFAULT_HEIGHT = 720
        const val MAX_PREVIEW_WIDTH = 1920
        const val MAX_PREVIEW_HEIGHT = 1080
        val NAME_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    }
}
