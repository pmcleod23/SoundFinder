package com.mcleod.soundfinder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {

    @Test fun newerVersions_areDetected() {
        assertTrue(Updater.isNewer("1.6.9", "1.6.8"))
        assertTrue(Updater.isNewer("v1.7", "1.6.8"))
        assertTrue(Updater.isNewer("1.6.10", "1.6.9")) // numeric, not alphabetical
        assertTrue(Updater.isNewer("2.0", "1.9.9"))
    }

    @Test fun sameOrOlderVersions_areNotNewer() {
        assertFalse(Updater.isNewer("1.6.8", "1.6.8"))
        assertFalse(Updater.isNewer("v1.6.8", "1.6.8"))
        assertFalse(Updater.isNewer("1.6", "1.6.0"))
        assertFalse(Updater.isNewer("1.6.7", "1.6.8"))
        assertFalse(Updater.isNewer("1.5.1", "1.6"))
    }

    // org.json isn't available in plain JVM unit tests (it's part of Android), so release JSON
    // parsing is checked on the phone rather than here.
    @Test fun repoUrl_pointsAtGitHub() {
        assertEquals("https://github.com/pmcleod23/SoundFinder", Updater.REPO_URL)
    }
}
