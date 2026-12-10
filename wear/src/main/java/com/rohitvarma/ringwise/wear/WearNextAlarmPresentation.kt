package com.rohitvarma.ringwise.wear

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class WearPhoneConnectionState(
    val known: Boolean = false,
    val connected: Boolean = false,
)

data class WearNextAlarmPresentation(
    val hasAlarm: Boolean,
    val time: String,
    val compactTime: String,
    val title: String,
    val date: String,
    val deliveryStatus: String,
    val compactStatus: String,
    val backupReady: Boolean,
    val contentDescription: String,
    val normalTime: String? = null,
    val effectiveAtEpochMilli: Long? = null,
)

internal fun wearNextAlarmPresentation(
    occurrence: WearOfflineOccurrence?,
    ringing: WearRingingState? = null,
    connection: WearPhoneConnectionState,
    hasOfflineBackup: Boolean,
    exactAlarmReady: Boolean,
    now: Instant = Instant.now(),
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    use24HourTime: Boolean = false,
): WearNextAlarmPresentation {
    if (ringing != null) {
        return WearNextAlarmPresentation(
            hasAlarm = true,
            time = "NOW",
            compactTime = "NOW",
            title = ringing.title,
            date = "Ringing now",
            deliveryStatus = "Open Ringwise to snooze or dismiss",
            compactStatus = "Tap to snooze or dismiss",
            backupReady = ringing.offlineBackup,
            contentDescription = "${ringing.title} is ringing now. Open Ringwise to snooze or dismiss.",
        )
    }

    val backupReady = hasOfflineBackup && exactAlarmReady
    val deliveryStatus = wearDeliveryStatus(
        connection = connection,
        hasCachedAlarm = hasOfflineBackup,
        backupReady = backupReady,
    )
    if (occurrence == null) {
        val title = "No upcoming alarm"
        return WearNextAlarmPresentation(
            hasAlarm = false,
            time = "--",
            compactTime = "--",
            title = title,
            date = "Schedule is clear",
            deliveryStatus = deliveryStatus,
            compactStatus = wearCompactDeliveryStatus(connection, backupReady),
            backupReady = false,
            contentDescription = "$title. $deliveryStatus.",
        )
    }

    val dateTime = Instant.ofEpochMilli(occurrence.effectiveAtEpochMilli).atZone(zoneId)
    val fullTimePattern = wearFullTimePattern(use24HourTime)
    val compactTimePattern = if (use24HourTime) "HH:mm" else "h:mma"
    val time = dateTime.format(DateTimeFormatter.ofPattern(fullTimePattern, locale))
    val compactTime = dateTime.format(DateTimeFormatter.ofPattern(compactTimePattern, locale))
        .replace("AM", "a")
        .replace("PM", "p")
    val today = now.atZone(zoneId).toLocalDate()
    val date = when (dateTime.toLocalDate()) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> dateTime.format(DateTimeFormatter.ofPattern("EEE, MMM d", locale))
    }
    val normalTime = occurrence.scheduledAtEpochMilli
        .takeUnless { it == occurrence.effectiveAtEpochMilli }
        ?.let { scheduledAt ->
            Instant.ofEpochMilli(scheduledAt)
                .atZone(zoneId)
                .format(DateTimeFormatter.ofPattern(fullTimePattern, locale))
        }
    return WearNextAlarmPresentation(
        hasAlarm = true,
        time = time,
        compactTime = compactTime,
        title = occurrence.title,
        date = date,
        deliveryStatus = deliveryStatus,
        compactStatus = wearCompactDeliveryStatus(connection, backupReady),
        backupReady = backupReady,
        contentDescription = "Next alarm ${occurrence.title}, $date at $time. $deliveryStatus.",
        normalTime = normalTime,
        effectiveAtEpochMilli = occurrence.effectiveAtEpochMilli,
    )
}

private fun wearFullTimePattern(use24HourTime: Boolean) = if (use24HourTime) "HH:mm" else "h:mm a"

/** The card's time text for any instant, so a dial preview reads exactly like the real time. */
internal fun wearAlarmTimeText(
    epochMilli: Long,
    use24HourTime: Boolean,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = Instant.ofEpochMilli(epochMilli)
    .atZone(zoneId)
    .format(DateTimeFormatter.ofPattern(wearFullTimePattern(use24HourTime), locale))

private fun wearDeliveryStatus(
    connection: WearPhoneConnectionState,
    hasCachedAlarm: Boolean,
    backupReady: Boolean,
): String = when {
    !connection.known && backupReady -> "Checking phone · Watch backup armed"
    !connection.known -> "Checking phone connection"
    connection.connected && backupReady -> "Phone connected · Watch backup armed"
    connection.connected && hasCachedAlarm -> "Phone connected · Watch backup needs access"
    connection.connected -> "Phone connected"
    backupReady -> "Phone offline · Watch backup armed"
    hasCachedAlarm -> "Phone offline · Watch backup unavailable"
    else -> "Phone offline · no cached alarm"
}

private fun wearCompactDeliveryStatus(
    connection: WearPhoneConnectionState,
    backupReady: Boolean,
): String = when {
    !connection.known && backupReady -> "Watch backup ready"
    !connection.known -> "Checking phone"
    connection.connected && backupReady -> "Phone + Watch ready"
    connection.connected -> "Phone connected"
    backupReady -> "Offline · Watch ready"
    else -> "Phone offline"
}
