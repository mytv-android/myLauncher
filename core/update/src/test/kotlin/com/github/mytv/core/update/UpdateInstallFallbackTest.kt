package com.github.mytv.core.update

import android.content.pm.PackageInstaller
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateInstallFallbackTest {
    @Test
    fun cancelledAndBlockedSessionsFallBack() {
        assertTrue(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_FAILURE_ABORTED))
        assertTrue(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_FAILURE_BLOCKED))
        assertTrue(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_FAILURE))
    }

    @Test
    fun packageAndDeviceFailuresDoNotFallBack() {
        assertFalse(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_FAILURE_INVALID))
        assertFalse(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_FAILURE_CONFLICT))
        assertFalse(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_FAILURE_STORAGE))
        assertFalse(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE))
        assertFalse(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_SUCCESS))
        assertFalse(shouldFallbackToSystemInstaller(PackageInstaller.STATUS_PENDING_USER_ACTION))
    }

    @Test
    fun legacyAndroidVersionsPreferSystemInstallerBeforeSession() {
        assertTrue(preferSystemInstallerBeforeSession(30))
        assertFalse(preferSystemInstallerBeforeSession(31))
    }
}
