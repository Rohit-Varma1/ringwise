package com.rohitvarma.ringwise.mobile.sync

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import java.time.Clock

class FirestoreAlarmCloudGateway(
    firestore: FirebaseFirestore,
    userId: String,
    private val clock: Clock = Clock.systemUTC(),
) : AlarmCloudGateway {
    private val alarms = firestore
        .collection("users")
        .document(userId.requirePathSegment("userId"))
        .collection("alarms")

    override suspend fun fetchServerSnapshot(): CloudAlarmSnapshot {
        // Source.SERVER is deliberate: a cache miss or network failure must not look like an empty
        // account during first sync.
        val snapshot = alarms.get(Source.SERVER).awaitResult()
        return FirestoreAlarmSnapshotDecoder.decode(
            documents = snapshot.documents.map { document ->
                FirestoreAlarmDocument(document.id, document.data.orEmpty())
            },
            readFromServerAt = clock.instant(),
        )
    }

    override suspend fun write(record: CloudAlarmRecord) {
        alarms.document(record.recordId.requirePathSegment("recordId"))
            .set(FirestoreAlarmCodec.encode(record))
            .awaitResult()
    }

    override suspend fun writeAllAtomically(records: List<CloudAlarmRecord>) {
        require(records.size <= MAX_FIRST_SYNC_WRITES) {
            "First sync has too many changes for one safe atomic upload"
        }
        require(records.map(CloudAlarmRecord::recordId).distinct().size == records.size) {
            "Atomic upload contains duplicate alarm IDs"
        }
        if (records.isEmpty()) return
        val batch = alarms.firestore.batch()
        records.forEach { record ->
            batch.set(
                alarms.document(record.recordId.requirePathSegment("recordId")),
                FirestoreAlarmCodec.encode(record),
            )
        }
        batch.commit().awaitResult()
    }

    private fun String.requirePathSegment(name: String): String = apply {
        require(isNotBlank()) { "$name cannot be blank" }
        require('/' !in this) { "$name cannot contain a path separator" }
    }

    private companion object {
        // Kept below Firestore's 500-operation batch ceiling for protocol headroom.
        const val MAX_FIRST_SYNC_WRITES = 450
    }
}
