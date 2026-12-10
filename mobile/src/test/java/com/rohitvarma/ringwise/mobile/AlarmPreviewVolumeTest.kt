package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmPreviewVolumeTest {
    @Test fun restoresOriginalWhenAndroidClampsTheRequestedVolume() {
        var systemVolume = 6
        val volume = AlarmPreviewVolume({ systemVolume }, { systemVolume = it.coerceAtLeast(3) })
        volume.apply(1)
        assertEquals(3, systemVolume)
        volume.restore()
        assertEquals(6, systemVolume)
    }

    @Test fun draggingSeveralLevelsRestoresTheOriginalVolumeOnce() {
        var systemVolume = 4
        val volume = AlarmPreviewVolume({ systemVolume }, { systemVolume = it })
        volume.apply(2)
        volume.apply(6)
        volume.apply(3)
        assertEquals(3, systemVolume)
        volume.restore()
        assertEquals(4, systemVolume)
        systemVolume = 5
        volume.restore()
        assertEquals(5, systemVolume)
    }

    @Test fun aVolumeKeyChangeIsPreservedAndTheNextPreviewUsesThatNewBaseline() {
        var systemVolume = 4
        val volume = AlarmPreviewVolume({ systemVolume }, { systemVolume = it })
        volume.apply(2)
        systemVolume = 6
        volume.restore()
        assertEquals(6, systemVolume)
        volume.apply(3)
        volume.restore()
        assertEquals(6, systemVolume)
    }

    @Test fun stoppingWithoutACustomPreviewDoesNotWriteSystemVolume() {
        var writes = 0
        val volume = AlarmPreviewVolume({ 4 }, { writes++ })
        volume.restore()
        assertEquals(0, writes)
    }
}
