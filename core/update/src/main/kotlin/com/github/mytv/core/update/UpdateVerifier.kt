package com.github.mytv.core.update

import java.io.File

/** Pure validation shared by the downloader and JVM tests. */
class UpdateVerifier(
    private val installed: InstalledAppIdentity,
    private val sdkInt: Int,
) {
    fun verify(
        manifest: UpdateManifest,
        apk: ApkMetadata,
        actualSize: Long,
        actualSha256: String,
    ): UpdateError? {
        if (apk.packageName != installed.packageName) {
            return UpdateError.PACKAGE
        }
        if (apk.versionCode <= installed.versionCode || apk.versionCode != manifest.versionCode) {
            return UpdateError.VERSION
        }
        if (manifest.minSdk > sdkInt || (apk.minSdk?.let { it > sdkInt } == true)) {
            return UpdateError.VERSION
        }
        if (!apk.signatureSha256.equals(installed.signatureSha256, ignoreCase = true)) {
            return UpdateError.SIGNATURE
        }
        if (actualSize != manifest.size) return UpdateError.SIZE
        if (!actualSha256.equals(manifest.sha256, ignoreCase = true)) return UpdateError.SHA256
        return null
    }
}

fun verifyUpdateAndDelete(
    installed: InstalledAppIdentity,
    sdkInt: Int,
    manifest: UpdateManifest,
    apk: ApkMetadata,
    file: File,
    actualSize: Long,
    actualSha256: String,
): UpdateError? {
    val error = UpdateVerifier(installed, sdkInt).verify(
        manifest = manifest,
        apk = apk,
        actualSize = actualSize,
        actualSha256 = actualSha256,
    )
    if (error != null) file.delete()
    return error
}
