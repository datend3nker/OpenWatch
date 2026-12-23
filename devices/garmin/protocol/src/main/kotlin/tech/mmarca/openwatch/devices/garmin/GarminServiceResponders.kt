package tech.mmarca.openwatch.devices.garmin

import java.util.UUID
import kotlin.random.Random

/**
 * Small watch-initiated conversations that must be answered, or the watch
 * retries every half minute and queues its errands. Keeps the auth exchange
 * and the FileSync transfer status.
 */
public object GarminServiceResponders {

    private const val OAUTH_REQUEST = 1
    private const val OAUTH_RESPONSE = 2

    /** The answer to the auth ask or to a transfer status ask; null when the message is something else. */
    public fun handle(payload: ByteArray): ByteArray? {
        val fields = readProtobuf(payload)
        protobufField(fields, GarminSmartService.AUTHENTICATION)?.bytes?.let { service ->
            if (protobufField(readProtobuf(service), OAUTH_REQUEST) != null) {
                return oauthResponse()
            }
        }
        // A watch that hands files over the FileSync service asks how the transfer stands.
        if (GarminFileSyncProtocol.isTransferStatusRequest(payload)) {
            return GarminFileSyncProtocol.transferStatusResponse()
        }
        return null
    }

    /** Fabricated OAuth credentials. Never used against a real service. */
    private fun oauthResponse(): ByteArray {
        GarminLog.log("[GARMIN-AUTH] watch asked for credentials; issuing fake ones")
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        fun secret() = (1..35).map { alphabet[Random.nextInt(alphabet.length)] }
            .joinToString("")
        val keys = ProtobufWriter()
            .string(1, UUID.randomUUID().toString())
            .string(2, secret())
            .string(3, UUID.randomUUID().toString())
            .string(4, secret())
            .toBytes()
        val response = ProtobufWriter()
            .nested(1, keys)
            .varint(2, 0)
            .toBytes()
        return ProtobufWriter()
            .nested(
                GarminSmartService.AUTHENTICATION,
                ProtobufWriter().nested(OAUTH_RESPONSE, response).toBytes(),
            )
            .toBytes()
    }
}
