package com.github.mytv.core.update

import android.content.pm.PackageInstaller

/**
 * 会话被取消、被拦截或笼统失败时，换 ROM 自己的安装器再试一次通常能过去。
 * 包损坏、签名冲突、空间不足、ABI 不兼容这些换安装器也没用，维持原提示。
 */
fun shouldFallbackToSystemInstaller(status: Int): Boolean = when (status) {
    PackageInstaller.STATUS_FAILURE_ABORTED,
    PackageInstaller.STATUS_FAILURE_BLOCKED,
    PackageInstaller.STATUS_FAILURE,
    -> true
    else -> false
}

fun updateInstallFailureFor(status: Int): UpdateInstallFailure = when (status) {
    PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateInstallFailure.UNKNOWN_SOURCES
    PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateInstallFailure.CANCELLED
    PackageInstaller.STATUS_FAILURE_INVALID -> UpdateInstallFailure.INVALID
    PackageInstaller.STATUS_FAILURE_CONFLICT -> UpdateInstallFailure.CONFLICT
    PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateInstallFailure.STORAGE
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UpdateInstallFailure.INCOMPATIBLE
    else -> UpdateInstallFailure.OTHER
}
