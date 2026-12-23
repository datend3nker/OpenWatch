package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** A band's faces and its screen, as the watch faces screen shows them. */
data class HuaweiWatchFaceShelf(val faces: List<HuaweiWatchFace>, val screen: HuaweiScreen)

/** How installing a face file ended. */
enum class HuaweiFaceInstall { INSTALLED, NOT_A_FACE, WRONG_SCREEN, REFUSED }

/** How setting the photo face's picture ended. */
enum class HuaweiPhotoSet { SET, NOT_A_PICTURE, NO_PHOTO_FACE, REFUSED }

/** What the watch faces screen does to a band's faces. */
interface HuaweiWatchFaceActions {
    suspend fun shelf(deviceId: String): HuaweiWatchFaceShelf

    suspend fun activate(deviceId: String, face: HuaweiWatchFace)

    suspend fun delete(deviceId: String, face: HuaweiWatchFace)

    /** Installs the face file [bytes], checked first against the band's screen; [onProgress] hears the percent sent. */
    suspend fun install(deviceId: String, bytes: ByteArray, onProgress: (Int) -> Unit): HuaweiFaceInstall

    /** Sets the picture [image] (a JPEG, PNG or any the phone reads) as the photo face's background, and makes the face current. */
    suspend fun setPhoto(deviceId: String, image: ByteArray, onProgress: (Int) -> Unit): HuaweiPhotoSet = HuaweiPhotoSet.NO_PHOTO_FACE
}

/** Lists, switches, deletes and installs a band's watch faces over its held link, or a link of its own. */
@Singleton
class HuaweiWatchFacesService @Inject constructor(
    private val registry: DeviceRegistry,
    private val sessions: HuaweiSessions,
    private val store: HuaweiStore,
    private val pictures: HuaweiPictures,
) : HuaweiWatchFaceActions {
    private val log = HuaweiLog

    /** Whether the band said, at its last session, that it has watch faces to manage. */
    fun available(deviceId: String): Boolean =
        store.capabilities(deviceId).supports(HuaweiWatchFaces.SERVICE, HuaweiWatchFaces.PARAMS)

    override suspend fun shelf(deviceId: String): HuaweiWatchFaceShelf = withFaces(deviceId) { HuaweiWatchFaceShelf(it.list(), it.screen()) }

    override suspend fun activate(deviceId: String, face: HuaweiWatchFace) = withFaces(deviceId) { it.activate(face) }

    override suspend fun delete(deviceId: String, face: HuaweiWatchFace) = withFaces(deviceId) { it.delete(face) }

    override suspend fun install(deviceId: String, bytes: ByteArray, onProgress: (Int) -> Unit): HuaweiFaceInstall {
        val face = HuaweiWatchFacePackage.read(bytes) ?: return HuaweiFaceInstall.NOT_A_FACE
        return withFaces(deviceId) { faces ->
            when {
                !face.fits(faces.screen()) -> HuaweiFaceInstall.WRONG_SCREEN
                else -> try {
                    faces.install(face, onProgress)
                    HuaweiFaceInstall.INSTALLED
                } catch (_: HuaweiUploadRefusedException) {
                    HuaweiFaceInstall.REFUSED
                }
            }
        }
    }

    override suspend fun setPhoto(deviceId: String, image: ByteArray, onProgress: (Int) -> Unit): HuaweiPhotoSet = withLink(deviceId) { link ->
        val faces = HuaweiWatchFaces(link, store.capabilities(deviceId))
        val face = faces.list().firstOrNull { it.photo } ?: return@withLink HuaweiPhotoSet.NO_PHOTO_FACE
        val screen = faces.screen()
        if (screen.width <= 0 || screen.height <= 0) return@withLink HuaweiPhotoSet.REFUSED
        val photo = HuaweiPhotoFace(link)
        val params = photo.params()
        val pixels = pictures.fit(image, screen.width, screen.height) ?: return@withLink HuaweiPhotoSet.NOT_A_PICTURE
        val file = if (params.ownFormat) {
            HuaweiPhotoFace.encode(screen.width, screen.height, pixels, params.imageOption)
        } else {
            pictures.png(screen.width, screen.height, pixels)
        }
        try {
            // A new name each time: the band asks for no file under a name it has.
            photo.send("bg_${System.currentTimeMillis()}.png", file, params, onProgress)
            faces.activate(face)
            log.log("photo face: picture set, ${file.size} byte(s), ${if (params.ownFormat) "band format ${params.imageOption}" else "png"}")
            HuaweiPhotoSet.SET
        } catch (error: HuaweiRefusedException) {
            log.log("photo face: refused (${error.code})")
            HuaweiPhotoSet.REFUSED
        } catch (error: HuaweiUploadRefusedException) {
            log.log("photo face: file refused (${error.code ?: "silent"})")
            HuaweiPhotoSet.REFUSED
        }
    }

    private suspend fun <T> withFaces(deviceId: String, body: suspend (HuaweiWatchFaces) -> T): T =
        withLink(deviceId) { link -> body(HuaweiWatchFaces(link, store.capabilities(deviceId))) }

    private suspend fun <T> withLink(deviceId: String, body: suspend (HuaweiLink) -> T): T {
        val device: BleSensorDevice = registry.devices.firstOrNull { it.id == deviceId } ?: throw HuaweiNotPairedException()
        return sessions.open(device, RadioLeaseOwner.SETTINGS, body)
    }
}
