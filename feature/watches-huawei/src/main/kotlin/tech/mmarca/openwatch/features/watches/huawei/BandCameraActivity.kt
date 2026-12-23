package tech.mmarca.openwatch.features.watches.huawei

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.devices.huawei.HuaweiCameraEvent
import tech.mmarca.openwatch.devices.huawei.HuaweiCameraRelay
import tech.mmarca.openwatch.ui.theme.OpenWatchTheme
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * The camera the band's camera app works as a remote shutter: the back camera's preview and a
 * shutter button, a picture taken when the band asks and saved to the gallery, the screen
 * closed when the band says. Opened from the band's panel, or by the band.
 */
@AndroidEntryPoint
class BandCameraActivity : ComponentActivity() {

    @Inject
    lateinit var relay: HuaweiCameraRelay

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            finish()
            return
        }
        setContent { OpenWatchTheme { BandCamera() } }
    }

    override fun onStop() {
        super.onStop()
        lifecycleScope.launch { relay.screenOpen(false) }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @Composable
    private fun BandCamera() {
        var permitted by remember { mutableStateOf(checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permitted = granted
            if (!granted) finish()
        }
        LaunchedEffect(Unit) { if (!permitted) ask.launch(Manifest.permission.CAMERA) }
        if (!permitted) return
        var note by remember { mutableStateOf<Int?>(null) }
        val shooter = remember {
            BandCameraShooter(applicationContext) { saved -> runOnUiThread { note = if (saved) R.string.huawei_camera_saved else R.string.huawei_camera_failed } }
        }
        val ready = remember { shooter.prepare() }
        LaunchedEffect(Unit) {
            relay.screenOpen(true)
            relay.events.collect { event ->
                when (event) {
                    HuaweiCameraEvent.SHOOT -> shooter.shoot(displayDegrees())
                    HuaweiCameraEvent.CLOSE -> finish()
                    HuaweiCameraEvent.OPEN -> Unit
                }
            }
        }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { shooter.close() } }
        Column(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(Spacing.lg),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.huawei_camera_hint), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            if (ready) {
                // The sensor's size is landscape: upright, the screen shows it turned.
                val upright = displayDegrees() % HALF_TURN == 0
                val size = shooter.previewSize
                AndroidView(
                    factory = { context -> TextureView(context).apply { surfaceTextureListener = opener(shooter, this) } },
                    modifier = Modifier.fillMaxWidth().aspectRatio(if (upright) size.height.toFloat() / size.width else size.width.toFloat() / size.height),
                )
            } else {
                Text(stringResource(R.string.huawei_camera_none), color = Color.White)
            }
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                FilledIconButton(onClick = { shooter.shoot(displayDegrees()) }, enabled = ready, modifier = Modifier.size(ShutterSize)) {
                    Icon(Icons.Outlined.PhotoCamera, contentDescription = stringResource(R.string.huawei_camera_shoot))
                }
            }
            Text(note?.let { stringResource(it) }.orEmpty(), color = Color.White, style = MaterialTheme.typography.bodySmall)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun opener(shooter: BandCameraShooter, view: TextureView) = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            turn(view, shooter, width, height)
            shooter.open(texture)
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = turn(view, shooter, width, height)
        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean = true
        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }

    /** How far the phone is turned from its natural way up, in degrees. */
    @Suppress("DEPRECATION")
    private fun displayDegrees(): Int {
        val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.rotation ?: Surface.ROTATION_0 else windowManager.defaultDisplay.rotation
        return rotation * QUARTER_TURN
    }

    /** Turns the preview for a phone held sideways, filling the view, as the platform's camera sample does. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun turn(view: TextureView, shooter: BandCameraShooter, width: Int, height: Int) {
        val degrees = displayDegrees()
        val matrix = Matrix()
        val centerX = width / 2f
        val centerY = height / 2f
        if (degrees % HALF_TURN != 0) {
            val viewRect = RectF(0f, 0f, width.toFloat(), height.toFloat())
            val size = shooter.previewSize
            val bufferRect = RectF(0f, 0f, size.height.toFloat(), size.width.toFloat())
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = maxOf(height.toFloat() / size.height, width.toFloat() / size.width)
            matrix.postScale(scale, scale, centerX, centerY)
            matrix.postRotate(degrees - HALF_TURN.toFloat(), centerX, centerY)
        } else if (degrees == HALF_TURN) {
            matrix.postRotate(HALF_TURN.toFloat(), centerX, centerY)
        }
        view.setTransform(matrix)
    }

    private companion object {
        val ShutterSize = 72.dp
        const val QUARTER_TURN = 90
        const val HALF_TURN = 180
    }
}
