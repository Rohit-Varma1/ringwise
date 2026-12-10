package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSearchTest {
    private fun find(query: String) = SettingsSearchEntry.entries.filter { it.matches(query) }

    @Test
    fun findsOptionsInsidePages() {
        assertEquals(listOf(SettingsSearchEntry.ANNOUNCE), find("tasker"))
        assertEquals(listOf(SettingsSearchEntry.SOUND), find("vibrate"))
        assertEquals(listOf(SettingsSearchEntry.SOUND), find("ramp"))
        assertEquals(setOf(SettingsSearchEntry.VOICE_CONTROLS, SettingsSearchEntry.CLOUD_SYNC), find("watch").toSet())
    }

    @Test
    fun everyWordMustMatchAndCaseIsIgnored() {
        assertEquals(listOf(SettingsSearchEntry.SOUND), find("SYSTEM volume"))
        assertEquals(emptyList<SettingsSearchEntry>(), find("volume banana"))
        assertEquals(SettingsSearchEntry.entries, find("   "))
    }

    @Test
    fun findsUpdateCheck() {
        assertEquals(
            listOf(SettingsSearchEntry.APP_UPDATES, SettingsSearchEntry.UPDATE_NOTIFICATIONS),
            find("update"),
        )
        assertEquals(
            listOf(SettingsSearchEntry.APP_UPDATES, SettingsSearchEntry.UPDATE_NOTIFICATIONS),
            find("new version"),
        )
        assertEquals(listOf(SettingsSearchEntry.UPDATE_NOTIFICATIONS), find("notify"))
    }

    @Test
    fun partialWordsMatchWhileTyping() {
        assertEquals(true, SettingsSearchEntry.SNOOZE.matches("snoo"))
        assertEquals(true, SettingsSearchEntry.BACKUP.matches("heavy"))
    }

    @Test fun widgetTimingsHaveTheirOwnSearchableSettingsPage() {
        assertEquals(listOf(SettingsSearchEntry.WIDGET_ADJUSTMENTS), find("widget earlier"))
        assertEquals(listOf(SettingsSearchEntry.WIDGET_ADJUSTMENTS), find("home screen timing"))
    }
}
