package cloud.chii.dshmobile.store

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Matches the native Session's ordinary history window (client/sessions/session.ts). */
internal fun historyPageRequest(sessionId: String, beforeSeq: Long): JsonObject = buildJsonObject {
    putJsonObject("address") { put("kind", "session"); put("sessionId", sessionId) }
    put("maxMessages", 500)
    putJsonObject("turnWindow") { put("minMessages", 50); put("minTurns", 2) }
    put("beforeSeq", beforeSeq)
}
