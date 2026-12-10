package com.rohitvarma.ringwise.mobile.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AlarmEntity::class,
        RotationStepEntity::class,
        OccurrenceEntity::class,
        SyncOutboxEntity::class,
        AlarmTombstoneEntity::class,
        SyncRecordStateEntity::class,
        SyncLocalMetadataEntity::class,
        SyncConflictEntity::class,
        OccurrenceAdjustmentEntity::class,
        ReliabilityEventEntity::class,
        WakeConfirmationEntity::class,
        RingChangeEntity::class,
    ],
    version = 9,
    exportSchema = false,
)
abstract class AlarmDatabase : RoomDatabase() {
    abstract fun alarmDao(): AlarmDao
    abstract fun occurrenceDao(): OccurrenceDao
    abstract fun occurrenceAdjustmentDao(): OccurrenceAdjustmentDao
    abstract fun reliabilityEventDao(): ReliabilityEventDao
    abstract fun wakeConfirmationDao(): WakeConfirmationDao
    abstract fun syncDao(): SyncDao
    abstract fun ringChangeDao(): RingChangeDao

    companion object {
        @Volatile
        private var instance: AlarmDatabase? = null

        fun getInstance(context: Context): AlarmDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AlarmDatabase::class.java,
                    "ringwise.db",
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                    )
                    .build()
                    .also { instance = it }
            }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE alarms ADD COLUMN maxOccurrences INTEGER",
                    "ALTER TABLE alarms ADD COLUMN calendarPatternType TEXT",
                    "ALTER TABLE alarms ADD COLUMN calendarMonth INTEGER",
                    "ALTER TABLE alarms ADD COLUMN calendarDayOfMonth INTEGER",
                    "ALTER TABLE alarms ADD COLUMN calendarWeekOrdinal INTEGER",
                    "ALTER TABLE alarms ADD COLUMN calendarDayOfWeek INTEGER",
                    "ALTER TABLE alarms ADD COLUMN dateOverflowPolicy TEXT",
                ).forEach(db::execSQL)
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_outbox` (" +
                        "`recordType` TEXT NOT NULL, " +
                        "`recordId` TEXT NOT NULL, " +
                        "`operation` TEXT NOT NULL, " +
                        "`commandId` TEXT NOT NULL, " +
                        "`baseCloudRevision` INTEGER, " +
                        "`localRevision` INTEGER NOT NULL, " +
                        "`deviceId` TEXT NOT NULL, " +
                        "`createdAtEpochMilli` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`recordType`, `recordId`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_outbox_createdAtEpochMilli` " +
                        "ON `sync_outbox` (`createdAtEpochMilli`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `alarm_tombstones` (" +
                        "`alarmId` TEXT NOT NULL, " +
                        "`revision` INTEGER NOT NULL, " +
                        "`deletedAtEpochMilli` INTEGER NOT NULL, " +
                        "`deletedByDeviceId` TEXT NOT NULL, " +
                        "PRIMARY KEY(`alarmId`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_alarm_tombstones_deletedAtEpochMilli` " +
                        "ON `alarm_tombstones` (`deletedAtEpochMilli`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_record_state` (" +
                        "`recordType` TEXT NOT NULL, " +
                        "`recordId` TEXT NOT NULL, " +
                        "`cloudRevision` INTEGER NOT NULL, " +
                        "`cloudFingerprint` TEXT NOT NULL, " +
                        "`lastCommandId` TEXT NOT NULL, " +
                        "`acknowledgedAtEpochMilli` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`recordType`, `recordId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_local_metadata` (" +
                        "`key` TEXT NOT NULL, " +
                        "`value` TEXT NOT NULL, " +
                        "PRIMARY KEY(`key`))",
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_conflicts` (" +
                        "`recordType` TEXT NOT NULL, " +
                        "`recordId` TEXT NOT NULL, " +
                        "`localRevision` INTEGER NOT NULL, " +
                        "`localDeleted` INTEGER NOT NULL, " +
                        "`localPayload` TEXT, " +
                        "`localFingerprint` TEXT, " +
                        "`localCommandId` TEXT, " +
                        "`remoteRevision` INTEGER NOT NULL, " +
                        "`remoteBaseRevision` INTEGER, " +
                        "`remoteDeleted` INTEGER NOT NULL, " +
                        "`remotePayload` TEXT, " +
                        "`remoteFingerprint` TEXT, " +
                        "`remoteCommandId` TEXT NOT NULL, " +
                        "`detectedAtEpochMilli` INTEGER NOT NULL, " +
                        "`status` TEXT NOT NULL, " +
                        "PRIMARY KEY(`recordType`, `recordId`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_conflicts_detectedAtEpochMilli` " +
                        "ON `sync_conflicts` (`detectedAtEpochMilli`)",
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alarms ADD COLUMN googleTaskListId TEXT")
                db.execSQL("ALTER TABLE alarms ADD COLUMN googleTaskId TEXT")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `occurrence_adjustments` (" +
                        "`id` TEXT NOT NULL, " +
                        "`alarmId` TEXT NOT NULL, " +
                        "`alarmRevision` INTEGER NOT NULL, " +
                        "`scheduleFingerprint` TEXT NOT NULL, " +
                        "`scheduledAtEpochMilli` INTEGER NOT NULL, " +
                        "`adjustedAtEpochMilli` INTEGER NOT NULL, " +
                        "`updatedAtEpochMilli` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_occurrence_adjustments_alarmId` " +
                        "ON `occurrence_adjustments` (`alarmId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_occurrence_adjustments_scheduledAtEpochMilli` " +
                        "ON `occurrence_adjustments` (`scheduledAtEpochMilli`)",
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `reliability_events` (" +
                        "`id` TEXT NOT NULL, " +
                        "`occurrenceId` TEXT NOT NULL, " +
                        "`alarmId` TEXT NOT NULL, " +
                        "`alarmLabel` TEXT NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`scheduledAtEpochMilli` INTEGER NOT NULL, " +
                        "`effectiveAtEpochMilli` INTEGER NOT NULL, " +
                        "`eventAtEpochMilli` INTEGER NOT NULL, " +
                        "`detail` TEXT, " +
                        "`source` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                listOf("occurrenceId", "alarmId", "type", "eventAtEpochMilli").forEach { column ->
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_reliability_events_$column` " +
                            "ON `reliability_events` (`$column`)",
                    )
                }
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE alarms ADD COLUMN wakeConfirmationMode TEXT NOT NULL " +
                        "DEFAULT 'USE_APP_SETTING'",
                )
                db.execSQL(
                    "ALTER TABLE occurrences ADD COLUMN snoozeCount INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `wake_confirmations` (" +
                        "`occurrenceId` TEXT NOT NULL, " +
                        "`alarmId` TEXT NOT NULL, " +
                        "`expectedOccurrenceUpdatedAtEpochMilli` INTEGER NOT NULL, " +
                        "`dueAtEpochMilli` INTEGER NOT NULL, " +
                        "`attemptsRemaining` INTEGER NOT NULL, " +
                        "`createdAtEpochMilli` INTEGER NOT NULL, " +
                        "`updatedAtEpochMilli` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`occurrenceId`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_wake_confirmations_dueAtEpochMilli` " +
                        "ON `wake_confirmations` (`dueAtEpochMilli`)",
                )
            }
        }
        /** Skips and moves shared with the account's other phones (ring_changes). */
        internal val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ring_changes` (" +
                        "`key` TEXT NOT NULL, " +
                        "`alarmId` TEXT NOT NULL, " +
                        "`scheduledAtEpochMilli` INTEGER NOT NULL, " +
                        "`kind` TEXT NOT NULL, " +
                        "`effectiveAtEpochMilli` INTEGER, " +
                        "`alarmRevision` INTEGER NOT NULL, " +
                        "`serverVersion` INTEGER NOT NULL, " +
                        "`pendingPush` INTEGER NOT NULL, " +
                        "`applied` INTEGER NOT NULL, " +
                        "`changedAtEpochMilli` INTEGER NOT NULL, " +
                        "`deviceId` TEXT NOT NULL, " +
                        "PRIMARY KEY(`key`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ring_changes_alarmId` ON `ring_changes` (`alarmId`)",
                )
            }
        }
    }
}
