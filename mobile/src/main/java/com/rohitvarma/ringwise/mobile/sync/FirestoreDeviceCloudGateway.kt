package com.rohitvarma.ringwise.mobile.sync

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source

class FirestoreDeviceCloudGateway(
    private val firestore: FirebaseFirestore,
    userId: String,
    deviceId: String,
) : DeviceCloudGateway {
    private val device: DocumentReference = firestore
        .collection("users")
        .document(userId.requirePathSegment("userId"))
        .collection("devices")
        .document(deviceId.requirePathSegment("deviceId"))

    override suspend fun registerViewOnly(name: String): CloudDeviceRecord {
        require(name.isNotBlank() && name.length <= CloudDeviceRecord.MAX_NAME_LENGTH)
        firestore.runTransaction { transaction ->
            val existing = transaction.get(device)
            if (!existing.exists()) {
                transaction.set(
                    device,
                    FirestoreDeviceCodec.encodeNewViewOnly(device.id, name),
                )
            }
        }.awaitResult()
        return requireNotNull(fetchCurrentFromServer()) {
            "Firebase did not return the registered device"
        }
    }

    override suspend fun fetchCurrentFromServer(): CloudDeviceRecord? {
        val snapshot = device.get(Source.SERVER).awaitResult()
        if (!snapshot.exists()) return null
        return FirestoreDeviceCodec.decode(snapshot.id, snapshot.data.orEmpty())
    }

    override suspend fun setRingEnabledAfterConfirmation(enabled: Boolean): CloudDeviceRecord {
        firestore.runTransaction { transaction ->
            val snapshot = transaction.get(device)
            require(snapshot.exists()) { "Device must be registered before changing ringing" }
            val current = FirestoreDeviceCodec.decode(snapshot.id, snapshot.data.orEmpty())
            transaction.set(
                device,
                FirestoreDeviceCodec.encodeUpdate(current.copy(ringEnabled = enabled)),
            )
        }.awaitResult()
        return requireNotNull(fetchCurrentFromServer()) {
            "Firebase did not return the updated device"
        }
    }

    private fun String.requirePathSegment(name: String): String = apply {
        require(isNotBlank()) { "$name cannot be blank" }
        require('/' !in this) { "$name cannot contain a path separator" }
    }
}
