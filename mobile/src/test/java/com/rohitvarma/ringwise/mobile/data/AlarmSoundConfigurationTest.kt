package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmSoundConfigurationTest {
    @Test
    fun create_preservesUserSoundAndExactOverridePercentage() {
        assertEquals(
            AlarmSoundConfiguration(
                type = AlarmSoundType.RINGTONE,
                uriString = "content://media/ringtone/42",
                useSystemVolume = false,
                volumePercent = 12,
            ),
            AlarmSoundConfiguration.create(
                type = AlarmSoundType.RINGTONE,
                uriString = " content://media/ringtone/42 ",
                useSystemVolume = false,
                volumePercent = 12,
            ),
        )
    }

    @Test
    fun create_clampsVolumeToSafeRange() {
        assertEquals(
            1,
            AlarmSoundConfiguration.create(
                AlarmSoundType.ALARM,
                null,
                useSystemVolume = false,
                volumePercent = 0,
            ).volumePercent,
        )
        assertEquals(
            100,
            AlarmSoundConfiguration.create(
                AlarmSoundType.ALARM,
                null,
                useSystemVolume = false,
                volumePercent = 101,
            ).volumePercent,
        )
    }
}
