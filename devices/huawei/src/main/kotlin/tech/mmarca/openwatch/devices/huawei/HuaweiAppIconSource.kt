package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.createBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** An app on the phone as a band's icon app knows it: its label, its version, and its icon drawn at a size. */
interface HuaweiAppIconSource {
    /** The app's label and version code; null for an app the phone does not show OpenWatch. */
    fun app(packageName: String): Pair<String, Long>?

    /** The app's icon drawn [width] x [height], its pixels in ARGB a row after another; null without one. */
    fun pixels(packageName: String, width: Int, height: Int): IntArray?
}

/** [HuaweiAppIconSource] from the package manager: only apps OpenWatch may see (those with a launcher icon) are found. */
@Singleton
class AndroidHuaweiAppIconSource @Inject constructor(@param:ApplicationContext private val context: Context) : HuaweiAppIconSource {

    override fun app(packageName: String): Pair<String, Long>? = try {
        val manager = context.packageManager
        val info = manager.getPackageInfo(packageName, 0)
        val label = info.applicationInfo?.loadLabel(manager)?.toString()?.takeIf(String::isNotBlank) ?: return null
        label to PackageInfoCompat.getLongVersionCode(info)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    override fun pixels(packageName: String, width: Int, height: Int): IntArray? {
        val icon = try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        val bitmap = createBitmap(width, height)
        return try {
            icon.setBounds(0, 0, width, height)
            icon.draw(Canvas(bitmap))
            IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        } finally {
            bitmap.recycle()
        }
    }
}
