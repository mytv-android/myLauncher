package com.github.mytv.core.update

import android.content.pm.PackageInstaller

fun updateInstallFailureFor(status: Int): UpdateInstallFailure = when (status) {
    PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateInstallFailure.UNKNOWN_SOURCES
    PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateInstallFailure.CANCELLED
    PackageInstaller.STATUS_FAILURE_INVALID -> UpdateInstallFailure.INVALID
    PackageInstaller.STATUS_FAILURE_CONFLICT -> UpdateInstallFailure.CONFLICT
    PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateInstallFailure.STORAGE
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UpdateInstallFailure.INCOMPATIBLE
    else -> UpdateInstallFailure.OTHER
}
