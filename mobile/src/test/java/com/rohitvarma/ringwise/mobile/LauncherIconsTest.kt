package com.rohitvarma.ringwise.mobile

import android.content.pm.PackageManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherIconsTest {
    @Test
    fun untouchedInstallShowsLimeWave() {
        assertEquals(LauncherIcon.LIME_WAVE, LauncherIcon.resolve { PackageManager.COMPONENT_ENABLED_STATE_DEFAULT })
    }

    @Test
    fun everyChoiceShowsExactlyThatIcon() {
        LauncherIcon.entries.forEach { chosen ->
            val states = LauncherIcon.statesFor(chosen)
            assertEquals(listOf(chosen), LauncherIcon.entries.filter { it.isShown(states.getValue(it)) })
            assertEquals(chosen, LauncherIcon.resolve { states.getValue(it) })
        }
    }

    @Test
    fun pickingTheDefaultRestoresManifestDefaults() {
        assertEquals(
            setOf(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT),
            LauncherIcon.statesFor(LauncherIcon.DEFAULT).values.toSet(),
        )
    }

    @Test
    fun manifestDeclaresOneLauncherAliasPerIcon() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val aliases = Regex("""android:name="\.(LauncherIcon\w+)"\s+android:enabled="(true|false)"""")
            .findAll(manifest)
            .associate { it.groupValues[1] to it.groupValues[2].toBoolean() }
        assertEquals(
            LauncherIcon.entries.associate { "LauncherIcon${it.aliasSuffix}" to it.enabledByDefault },
            aliases,
        )
        // Only the aliases may be launcher entries, or MainActivity would add a second icon.
        assertEquals(aliases.size, Regex("android.intent.category.LAUNCHER").findAll(manifest).count())
        // Notifications show the application icon, so the default launcher icon must match it.
        assertEquals(
            listOf("@mipmap/ic_launcher_lime_wave"),
            Regex("""<application[^>]*android:icon="([^"]+)"""").findAll(manifest).map { it.groupValues[1] }.toList(),
        )
    }
}
