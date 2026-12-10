package com.rohitvarma.ringwise.wear

import android.content.Context

internal fun phoneClearBlocksState(
    clearedExpectedUpdatedAtEpochMilli: Long,
    candidateExpectedUpdatedAtEpochMilli: Long,
): Boolean = clearedExpectedUpdatedAtEpochMilli != Long.MIN_VALUE &&
    (
        candidateExpectedUpdatedAtEpochMilli == Long.MIN_VALUE ||
            candidateExpectedUpdatedAtEpochMilli <= clearedExpectedUpdatedAtEpochMilli
        )

/**
 * Remembers phone ring-stop messages by occurrence version so late phone messages or the Watch's
 * already-scheduled offline backup cannot resurrect a handled alarm. A newer snoozed version of
 * the same occurrence is still allowed to ring normally.
 */
internal object WearPhoneClearStore {
    fun record(
        context: Context,
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ) {
        if (occurrenceId.isBlank() || expectedUpdatedAtEpochMilli == Long.MIN_VALUE) return
        val preferences = preferences(context)
        val existing = decode(preferences.getString(occurrenceId, null))
        val newestExpectedUpdatedAt = maxOf(
            expectedUpdatedAtEpochMilli,
            existing?.expectedUpdatedAtEpochMilli ?: Long.MIN_VALUE,
        )
        preferences.edit()
            .putString(
                occurrenceId,
                "$newestExpectedUpdatedAt\t${nowEpochMilli + RETENTION_MILLIS}",
            )
            .apply()
        removeExpired(preferences, nowEpochMilli)
    }

    fun blocks(
        context: Context,
        occurrenceId: String,
        candidateExpectedUpdatedAtEpochMilli: Long,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ): Boolean = blockingExpectedUpdatedAt(
        context = context,
        occurrenceId = occurrenceId,
        candidateExpectedUpdatedAtEpochMilli = candidateExpectedUpdatedAtEpochMilli,
        nowEpochMilli = nowEpochMilli,
    ) != null

    fun blockingExpectedUpdatedAt(
        context: Context,
        occurrenceId: String,
        candidateExpectedUpdatedAtEpochMilli: Long,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ): Long? {
        if (occurrenceId.isBlank()) return null
        val preferences = preferences(context)
        val clear = decode(preferences.getString(occurrenceId, null)) ?: return null
        if (clear.expiresAtEpochMilli <= nowEpochMilli) {
            preferences.edit().remove(occurrenceId).apply()
            return null
        }
        return clear.expectedUpdatedAtEpochMilli.takeIf {
            phoneClearBlocksState(
                clear.expectedUpdatedAtEpochMilli,
                candidateExpectedUpdatedAtEpochMilli,
            )
        }
    }

    private fun removeExpired(
        preferences: android.content.SharedPreferences,
        nowEpochMilli: Long,
    ) {
        val expired = preferences.all.mapNotNull { (key, value) ->
            val expiresAt = decode(value as? String)?.expiresAtEpochMilli
            key.takeIf { expiresAt != null && expiresAt <= nowEpochMilli }
        }
        if (expired.isEmpty()) return
        preferences.edit().apply {
            expired.forEach(::remove)
        }.apply()
    }

    private fun preferences(context: Context) = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    private fun decode(value: String?): PhoneClear? {
        val parts = value?.split('\t') ?: return null
        if (parts.size != 2) return null
        return PhoneClear(
            expectedUpdatedAtEpochMilli = parts[0].toLongOrNull() ?: return null,
            expiresAtEpochMilli = parts[1].toLongOrNull() ?: return null,
        )
    }

    private data class PhoneClear(
        val expectedUpdatedAtEpochMilli: Long,
        val expiresAtEpochMilli: Long,
    )

    private const val PREFERENCES_NAME = "wear_phone_clears"
    private const val RETENTION_MILLIS = 8 * 24 * 60 * 60_000L
}
