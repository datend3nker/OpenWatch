package tech.mmarca.openwatch.devices.huawei

import java.io.ByteArrayOutputStream

/** What the band's photo face takes: the picture's format and the face's layout, kept as it is. */
public class HuaweiPhotoParams(
    /** 2 for the band's own picture format, anything else for PNG. */
    public val imageType: Int,
    /** For the band's own format: 2 RGB565, 1 and the rest ARGB. */
    public val imageOption: Int,
    public val position: Int,
    public val style: Int,
    public val valueType: Int,
) {
    public val ownFormat: Boolean get() = imageType == OWN_FORMAT

    private companion object {
        const val OWN_FORMAT = 2
    }
}

/**
 * A picture as the background of the band's photo face (service 0x27): the face's parameters
 * asked (08), a new background named (09), which the band answers with how many files it wants,
 * then the picture sent as a background file (kind 3), in the band's own format or as PNG, as the
 * band said. As another port did it with a Band 10.
 */
public class HuaweiPhotoFace(private val link: HuaweiLink) {

    public suspend fun params(): HuaweiPhotoParams {
        val body = link.request(HuaweiWatchFaces.SERVICE, PARAMS, huaweiTlv { for (tag in PARAM_TAGS) empty(tag) }).tlv()
        return HuaweiPhotoParams(
            imageType = body.int(0x03) ?: -1,
            imageOption = body.int(0x0B) ?: -1,
            position = body.int(0x08) ?: 0,
            style = body.int(0x09) ?: 0,
            valueType = body.int(0x0A) ?: 0,
        )
    }

    /**
     * Names the background [name] as the face's, and sends [image] where the band asks for it.
     * Throws [HuaweiRefusedException] where the band refuses the name, and
     * [HuaweiUploadRefusedException] where it refuses the file.
     */
    public suspend fun send(name: String, image: ByteArray, params: HuaweiPhotoParams, onProgress: (Int) -> Unit = {}) {
        val answer = link.request(HuaweiWatchFaces.SERVICE, INFO, info(name, params)).tlv()
        val status = answer.int(0x7F) ?: OK
        if (status != OK) throw HuaweiRefusedException(status)
        if ((answer.int(0x08) ?: 0) > 0) HuaweiFileUpload(link).upload(HuaweiUploadFile(name, HuaweiFileUpload.BACKGROUND, image), onProgress)
    }

    public companion object {
        public const val PARAMS: Int = 0x08
        public const val INFO: Int = 0x09
        private const val OK = 100_000
        private val PARAM_TAGS = listOf(0x01, 0x02, 0x03, 0x04, 0x08, 0x09)

        /** The run marker of the band's picture format. */
        private const val RUN = 0x23456789
        private const val MAGIC = 0x4523
        private const val RGB565 = 2
        private const val ARGB_TAG = 0x8888
        private const val ARGB_PREMULTIPLIED_TAG = 0x8808
        private const val RGB565_TAG = 0x65F5

        /** A pair of equal RGB565 pixels repeated fewer times than this is written out. */
        private const val SHORTEST_RGB565_RUN = 8

        /** An ARGB pixel repeated fewer times than this is written out. */
        private const val SHORTEST_ARGB_RUN = 4

        public fun info(name: String, params: HuaweiPhotoParams): HuaweiTlv = huaweiTlv {
            byte(0x01, 1)
            child(0x82) { child(0x83) { byte(0x04, 0); string(0x05, name) } }
            byte(0x06, params.position)
            byte(0x07, params.style)
            byte(0x09, params.valueType)
        }

        /**
         * [pixels] (ARGB, a row after another) in the band's own picture format for [option]: a
         * header (the magic and the format, big-endian, then the size, little-endian), then RGB565
         * pixels in pairs, a long run of equal ones as the marker, the pixel twice and the pairs'
         * count; or ARGB words, a run of four or more as the marker, the pixel and the count.
         */
        public fun encode(width: Int, height: Int, pixels: IntArray, option: Int): ByteArray {
            require(pixels.size == width * height) { "the pixels are not the size's" }
            val out = ByteArrayOutputStream(pixels.size * 4 + 8)
            out.write(MAGIC shr 8)
            out.write(MAGIC and 0xFF)
            val tag = when (option) {
                RGB565 -> RGB565_TAG
                1 -> ARGB_PREMULTIPLIED_TAG
                else -> ARGB_TAG
            }
            out.write(tag shr 8)
            out.write(tag and 0xFF)
            out.short(width)
            out.short(height)
            if (option == RGB565) rgb565(out, pixels) else argb(out, pixels)
            return out.toByteArray()
        }

        private fun rgb565(out: ByteArrayOutputStream, pixels: IntArray) {
            var i = 0
            var run = 1
            while (i < pixels.size) {
                if (i == pixels.size - 1 || pixels[i] != pixels[i + 1]) {
                    when {
                        // A lone pixel goes with the next, the format holding pixels in pairs.
                        run == 1 -> {
                            out.rgb565(pixels[i])
                            out.rgb565(if (i < pixels.size - 1) pixels[i + 1] else 0)
                            i++
                        }
                        // An odd run leaves its last pixel to pair with the next.
                        run % 2 != 0 -> {
                            rgb565Run(out, pixels[i], run - 1)
                            i--
                        }
                        else -> rgb565Run(out, pixels[i], run)
                    }
                    run = 1
                } else {
                    run++
                }
                i++
            }
        }

        private fun rgb565Run(out: ByteArrayOutputStream, pixel: Int, count: Int) {
            if (count < SHORTEST_RGB565_RUN) {
                repeat(count) { out.rgb565(pixel) }
            } else {
                out.int(RUN)
                out.rgb565(pixel)
                out.rgb565(pixel)
                out.int(count / 2)
            }
        }

        private fun argb(out: ByteArrayOutputStream, pixels: IntArray) {
            var run = 1
            for (j in pixels.indices) {
                if (j == pixels.size - 1 || pixels[j] != pixels[j + 1]) {
                    if (run < SHORTEST_ARGB_RUN) {
                        repeat(run) { out.int(pixels[j]) }
                    } else {
                        out.int(RUN)
                        out.int(pixels[j])
                        out.int(run)
                    }
                    run = 1
                } else {
                    run++
                }
            }
        }

        private fun ByteArrayOutputStream.short(value: Int) {
            write(value and 0xFF)
            write((value shr 8) and 0xFF)
        }

        private fun ByteArrayOutputStream.int(value: Int) {
            short(value)
            short(value ushr 16)
        }

        private fun ByteArrayOutputStream.rgb565(argb: Int) =
            short((((argb shr 19) and 0x1F) shl 11) or (((argb shr 10) and 0x3F) shl 5) or ((argb shr 3) and 0x1F))
    }
}
