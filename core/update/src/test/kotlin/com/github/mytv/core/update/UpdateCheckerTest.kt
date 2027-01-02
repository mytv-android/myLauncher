package com.github.mytv.core.update

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    private val installed = InstalledAppIdentity(
        packageName = "com.github.mytv.launcher",
        versionCode = 100,
        signatureSha256 = "aaaa",
    )
    private val manifest = UpdateManifest(
        versionCode = 101,
        versionName = "1.0.1",
        minSdk = 23,
        url = "https://example.com/app.apk",
        size = 1234,
        sha256 = "bbbb",
        dm = null,
        notes = emptyList(),
    )
    private val apk = ApkMetadata(
        packageName = "com.github.mytv.launcher",
        versionCode = 101,
        signatureSha256 = "aaaa",
        minSdk = 23,
    )

    private fun tempApk(): File = File.createTempFile("update-test", ".apk")

    @Test
    fun startupCheckIsDueImmediately() {
        val schedule = UpdateSchedule()
        assertTrue(schedule.isDue(nowMillis = 10_000L, forceStartup = true))
    }

    @Test
    fun updatesAreDisabledOnAndroid6AndOlder() {
        assertFalse(UpdateSupport.isSupported(23))
        assertTrue(UpdateSupport.isSupported(24))
        assertTrue(UpdateSupport.isSupported(34))
    }

    @Test
    fun successfulCheckWaitsThreeHours() {
        val schedule = UpdateSchedule()
        schedule.recordSuccess(1_000L)
        assertEquals(UpdateSchedule.CHECK_INTERVAL_MS, schedule.nextDelayMillis(1_000L))
        assertEquals(false, schedule.isDue(1_000L + UpdateSchedule.CHECK_INTERVAL_MS - 1))
        assertEquals(true, schedule.isDue(1_000L + UpdateSchedule.CHECK_INTERVAL_MS))
    }

    @Test
    fun failuresUseThirtySecondTwoTenThirtyMinuteBackoff() {
        val schedule = UpdateSchedule()
        val expected = longArrayOf(30_000L, 120_000L, 600_000L, 1_800_000L, 1_800_000L)
        for (delay in expected) {
            schedule.recordFailure(5_000L)
            assertEquals(delay, schedule.nextDelayMillis(5_000L))
        }
    }

    @Test
    fun wrongPackageIsRejectedAndDeleted() {
        val file = tempApk()
        try {
            assertEquals(
                UpdateError.PACKAGE,
                verifyUpdateAndDelete(installed, 34, manifest, apk.copy(packageName = "com.example.other"), file, 1234, "bbbb"),
            )
            assertFalse(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test
    fun signatureMismatchIsRejectedAndDeleted() {
        val file = tempApk()
        try {
            assertEquals(
                UpdateError.SIGNATURE,
                verifyUpdateAndDelete(installed, 34, manifest, apk.copy(signatureSha256 = "cccc"), file, 1234, "bbbb"),
            )
            assertFalse(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test
    fun versionMustIncreaseAndMatchManifest() {
        val lowVersionFile = tempApk()
        val mismatchedManifestFile = tempApk()
        try {
            assertEquals(
                UpdateError.VERSION,
                verifyUpdateAndDelete(installed, 34, manifest, apk.copy(versionCode = 100), lowVersionFile, 1234, "bbbb"),
            )
            assertFalse(lowVersionFile.exists())
            assertEquals(
                UpdateError.VERSION,
                verifyUpdateAndDelete(installed, 34, manifest, apk.copy(versionCode = 102), mismatchedManifestFile, 1234, "bbbb"),
            )
            assertFalse(mismatchedManifestFile.exists())
        } finally {
            lowVersionFile.delete()
            mismatchedManifestFile.delete()
        }
    }

    @Test
    fun sha256MismatchIsRejectedAndDeleted() {
        val file = tempApk()
        try {
            assertEquals(
                UpdateError.SHA256,
                verifyUpdateAndDelete(installed, 34, manifest, apk, file, 1234, "cccc"),
            )
            assertFalse(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test
    fun sizeMismatchIsRejectedAndDeleted() {
        val file = tempApk()
        try {
            assertEquals(
                UpdateError.SIZE,
                verifyUpdateAndDelete(installed, 34, manifest, apk, file, 1233, "bbbb"),
            )
            assertFalse(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test
    fun validApkPassesAllChecksAndIsKept() {
        val file = tempApk()
        try {
            assertNull(verifyUpdateAndDelete(installed, 34, manifest, apk, file, 1234, "bbbb"))
            assertTrue(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test
    fun releaseNotesAreFilteredDeduplicatedAndSortedDescending() {
        val withNotes = manifest.copy(
            notes = listOf(
                ReleaseNote(99, "old"),
                ReleaseNote(101, "first"),
                ReleaseNote(103, "newer"),
                ReleaseNote(103, "duplicate"),
            ),
        )
        assertEquals(
            listOf(ReleaseNote(103, "newer"), ReleaseNote(101, "first")),
            withNotes.notesAfter(100),
        )
    }
}
