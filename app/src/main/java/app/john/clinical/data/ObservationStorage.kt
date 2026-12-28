package app.john.clinical.data

import app.john.clinical.model.*
import kotlinx.serialization.json.Json

internal object ObservationStorage {
    fun encode(session: ObservationSession) =
        Json.encodeToString(ObservationSession.serializer(), session).toByteArray()

    fun decode(bytes: ByteArray) = Json.decodeFromString(ObservationSession.serializer(), bytes.decodeToString())

    fun changed(before: ObservationBook?, after: ObservationBook, write: (Int, ObservationSession) -> Unit) {
        after.sessions.forEachIndexed { position, session ->
            if (before?.sessions?.getOrNull(position) !== session) write(position, session)
        }
    }
}
