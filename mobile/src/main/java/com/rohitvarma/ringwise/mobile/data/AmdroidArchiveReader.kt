package com.rohitvarma.ringwise.mobile.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.time.DayOfWeek
import java.util.zip.ZipInputStream

class AmdroidArchiveReader(context: Context) {
    private val cacheDirectory = context.applicationContext.cacheDir

    fun read(input: InputStream): AmdroidLegacySnapshot {
        val databaseFile = File.createTempFile("amdroid-import-", ".db", cacheDirectory)
        return try {
            extractDatabase(input, databaseFile)
            readDatabase(databaseFile)
        } finally {
            databaseFile.delete()
        }
    }

    private fun extractDatabase(input: InputStream, destination: File) {
        var found = false
        ZipInputStream(input.buffered()).use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                if (!entry.isDirectory && entry.name.substringAfterLast('/') == DATABASE_NAME) {
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val count = archive.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_DATABASE_BYTES) {
                                error("Heavy Sleeper database is larger than 32 MB")
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                    found = true
                    archive.closeEntry()
                    break
                }
                archive.closeEntry()
            }
        }
        require(found) { "ZIP does not contain alarmDb.db" }
    }

    @Suppress("DEPRECATION")
    private fun readDatabase(file: File): AmdroidLegacySnapshot {
        val database = SQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        )
        return database.use { db ->
            val alarms = db.rawQuery(ALARM_QUERY, null).use(::readAlarms)
            val (choices, usual) = db.rawQuery(SETTINGS_QUERY, null).use(::readSettings)
            AmdroidLegacySnapshot(
                alarms = alarms,
                snoozeChoices = choices,
                usualSnoozeMinutes = usual,
            )
        }
    }

    private fun readAlarms(cursor: Cursor): List<AmdroidAlarmRecord> = buildList {
        while (cursor.moveToNext()) {
            add(
                AmdroidAlarmRecord(
                    sourceId = cursor.long("_id"),
                    label = cursor.string("note").orEmpty(),
                    hour = cursor.int("hour"),
                    minute = cursor.int("minute"),
                    days = decodeAmdroidDays(DAY_COLUMNS.map { column -> cursor.int(column) }),
                    enabled = cursor.int("off") == 0,
                    recurrenceCode = cursor.int("recurrence"),
                    advancedRule = cursor.string("advancedRule"),
                    advancedStartDateEpochMilli = cursor.long("advancedStartDate"),
                    year = cursor.int("year"),
                    zeroBasedMonth = cursor.int("month"),
                    dayOfMonth = cursor.int("day"),
                    interval = cursor.int("interval"),
                    intervalFrom = cursor.int("intervalFrom"),
                    intervalTo = cursor.int("intervalTo"),
                ),
            )
        }
    }

    private fun readSettings(cursor: Cursor): Pair<List<Int>, Int?> {
        if (!cursor.moveToFirst()) return SnoozeConfiguration.DEFAULT_CHOICES to null
        val choices = cursor.string("snoozeAdjustPredefined")
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            .orEmpty()
        val usual = cursor.int("snoozeInterval").takeIf { it > 0 }
        return choices to usual
    }

    private fun Cursor.int(column: String): Int = getInt(getColumnIndexOrThrow(column))

    private fun Cursor.long(column: String): Long = getLong(getColumnIndexOrThrow(column))

    private fun Cursor.string(column: String): String? =
        getColumnIndexOrThrow(column).let { index -> if (isNull(index)) null else getString(index) }

    private companion object {
        const val DATABASE_NAME = "alarmDb.db"
        const val MAX_DATABASE_BYTES = 32L * 1024L * 1024L
        val DAY_COLUMNS = listOf(
            "monday",
            "tuesday",
            "wednesday",
            "thursday",
            "friday",
            "saturday",
            "sunday",
        )
        const val ALARM_QUERY = """
            SELECT _id, note, hour, minute,
                monday, tuesday, wednesday, thursday, friday, saturday, sunday,
                off, recurrence, advancedRule, advancedStartDate,
                year, month, day, interval, intervalFrom, intervalTo
            FROM scheduled_alarm
            WHERE COALESCE(deleted, 0) = 0 AND COALESCE(inactive, 0) = 0
            ORDER BY _id
        """
        const val SETTINGS_QUERY = """
            SELECT snoozeAdjustPredefined, snoozeInterval
            FROM settings
            WHERE _id = 0
            LIMIT 1
        """
    }
}

/** AMdroid stores selected weekdays as zero and unselected weekdays as one. */
internal fun decodeAmdroidDays(storedFlags: List<Int>): Set<DayOfWeek> {
    require(storedFlags.size == DayOfWeek.entries.size) { "Expected seven weekday flags" }
    return DayOfWeek.entries
        .zip(storedFlags)
        .filterTo(mutableSetOf()) { (_, storedFlag) -> storedFlag == 0 }
        .mapTo(mutableSetOf()) { (day, _) -> day }
}
