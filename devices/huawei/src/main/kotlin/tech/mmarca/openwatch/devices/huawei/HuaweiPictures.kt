package tech.mmarca.openwatch.devices.huawei

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** A picture made to fit a band's screen, for its photo face. */
interface HuaweiPictures {
    /** [image] decoded, cropped from its centre to the screen's shape and scaled to [width] x [height]: ARGB, a row after another; null for no picture. */
    fun fit(image: ByteArray, width: Int, height: Int): IntArray?

    /** [pixels] of [width] x [height] as a PNG file. */
    fun png(width: Int, height: Int, pixels: IntArray): ByteArray
}

/** [HuaweiPictures] with Android's decoder. Nothing is kept: the picture lives only while it is sent. */
@Singleton
class AndroidHuaweiPictures @Inject constructor() : HuaweiPictures {

    override fun fit(image: ByteArray, width: Int, height: Int): IntArray? {
        val source = BitmapFactory.decodeByteArray(image, 0, image.size) ?: return null
        val shape = width.toFloat() / height
        val (cropWidth, cropHeight) = if (source.width.toFloat() / source.height > shape) {
            (source.height * shape).toInt() to source.height
        } else {
            source.width to (source.width / shape).toInt()
        }
        val cropped = Bitmap.createBitmap(source, (source.width - cropWidth) / 2, (source.height - cropHeight) / 2, cropWidth, cropHeight)
        val scaled = cropped.scale(width, height)
        return IntArray(width * height).also { scaled.getPixels(it, 0, width, 0, 0, width, height) }
    }

    override fun png(width: Int, height: Int, pixels: IntArray): ByteArray {
        val bitmap = createBitmap(width, height)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, FULL_QUALITY, it) }.toByteArray()
    }

    private companion object {
        const val FULL_QUALITY = 100
    }
}
