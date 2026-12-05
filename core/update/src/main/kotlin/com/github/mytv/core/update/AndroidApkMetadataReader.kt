package com.github.mytv.core.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.util.Locale

interface ApkMetadataReader {
    fun read(apk: File): ApkMetadata?
    fun installed(packageName: String): InstalledAppIdentity?
}

class AndroidApkMetadataReader(private val context: Context) : ApkMetadataReader {
    override fun read(apk: File): ApkMetadata? {
        val info = archiveInfo(apk) ?: return null
        return ApkMetadata(
            packageName = info.packageName,
            versionCode = versionCodeOf(info),
            signatureSha256 = signatureSha256Of(info) ?: return null,
            minSdk = if (Build.VERSION.SDK_INT >= 24) info.applicationInfo?.minSdkVersion else null,
        )
    }

    override fun installed(packageName: String): InstalledAppIdentity? {
        val info = try {
            context.packageManager.getPackageInfo(packageName, archiveFlags())
        } catch (_: Exception) {
            null
        } ?: return null
        return InstalledAppIdentity(
            packageName = info.packageName,
            versionCode = versionCodeOf(info),
            signatureSha256 = signatureSha256Of(info) ?: return null,
        )
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(apk: File): PackageInfo? = try {
        context.packageManager.getPackageArchiveInfo(apk.absolutePath, archiveFlags())
    } catch (_: Exception) {
        null
    }

    private fun archiveFlags(): Int = if (Build.VERSION.SDK_INT >= 28) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }

    @Suppress("DEPRECATION")
    private fun versionCodeOf(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) {
        info.longVersionCode
    } else {
        info.versionCode.toLong()
    }

    @Suppress("DEPRECATION")
    private fun signatureSha256Of(info: PackageInfo): String? {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            val signing = info.signingInfo ?: return null
            if (signing.hasMultipleSigners()) {
                signing.apkContentsSigners
            } else {
                signing.signingCertificateHistory
            }
        } else {
            info.signatures
        }
        val first = signatures?.firstOrNull() ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(first.toByteArray())
        val builder = StringBuilder(digest.size * 2)
        for (byte in digest) builder.append(String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff))
        return builder.toString()
    }
}
