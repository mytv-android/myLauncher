package com.github.mytv.core.update

data class ReleaseNote(
    val versionCode: Long,
    val text: String,
)

data class UpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val minSdk: Int,
    val url: String,
    val size: Long,
    val sha256: String,
    val dm: String?,
    val notes: List<ReleaseNote>,
)

data class ApkMetadata(
    val packageName: String,
    val versionCode: Long,
    val signatureSha256: String,
    val minSdk: Int?,
)

data class InstalledAppIdentity(
    val packageName: String,
    val versionCode: Long,
    val signatureSha256: String,
)

data class DownloadedApk(
    val file: java.io.File,
    val size: Long,
    val sha256: String,
)

enum class UpdateError(val wireName: String) {
    PACKAGE("package"),
    SIGNATURE("signature"),
    VERSION("version"),
    SHA256("sha256"),
    SIZE("size"),
    NETWORK("network"),
}

enum class UpdateInstallFailure {
    UNKNOWN_SOURCES,
    CANCELLED,
    INVALID,
    CONFLICT,
    STORAGE,
    INCOMPATIBLE,
    BLOCKED,
    OTHER,
}

enum class UpdateInstallStage {
    IDLE,
    DOWNLOADING,
    INSTALLING,
    WAITING_FOR_CONFIRMATION,
    WAITING_INSTALLER,
}

data class UpdateMirrorOption(
    val id: String,
    val label: String,
)

data class UpdateState(
    val state: String = "idle",
    val available: UpdateManifest? = null,
    val lastError: UpdateError? = null,
    val progressPercent: Int? = null,
    val upToDate: Boolean = false,
    val permissionRequired: Boolean = false,
    val installStage: UpdateInstallStage = UpdateInstallStage.IDLE,
    val installFailure: UpdateInstallFailure? = null,
    val notes: List<ReleaseNote> = emptyList(),
    val mirrorId: String = UpdateMirrors.AUTO,
    val mirrors: List<UpdateMirrorOption> = emptyList(),
) {
    val busy: Boolean
        get() = state == "checking" || state == "downloading" ||
            installStage == UpdateInstallStage.INSTALLING ||
            installStage == UpdateInstallStage.WAITING_FOR_CONFIRMATION ||
            installStage == UpdateInstallStage.WAITING_INSTALLER
}

fun UpdateManifest.notesAfter(installedVersionCode: Long): List<ReleaseNote> =
    notes.filter { it.versionCode > installedVersionCode }
        .distinctBy { it.versionCode }
        .sortedByDescending { it.versionCode }
