package com.rohitvarma.ringwise.mobile.sync

interface AlarmCloudGateway {
    /** A failed server read throws; it is never converted into an empty snapshot. */
    suspend fun fetchServerSnapshot(): CloudAlarmSnapshot

    /** Creates or advances one revision. Firestore rules reject stale bases and physical deletes. */
    suspend fun write(record: CloudAlarmRecord)

    /** First sync is all-or-nothing so one rejected revision cannot leave a partial upload. */
    suspend fun writeAllAtomically(records: List<CloudAlarmRecord>)
}
