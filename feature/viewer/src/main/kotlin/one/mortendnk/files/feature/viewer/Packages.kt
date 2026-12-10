/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** What the APK viewer shows. Read from the archive only; nothing is installed. */
data class ApkInfo(
    val label: String,
    val icon: Drawable?,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int?,
    val targetSdk: Int?,
    val permissions: List<String>,
    /** SHA-256 of each signing certificate, as colon-separated hex. */
    val signers: List<String>,
    /** Version of the same package installed on this device, if any. */
    val installedVersion: String?,
)

object Packages {
    fun read(context: Context, apk: File): ApkInfo {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_PERMISSIONS or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info: PackageInfo = pm.getPackageArchiveInfo(apk.path, flags) ?: throw IOException("not a valid APK")
        val app = info.applicationInfo
        // Label and icon are resolved from the archive itself.
        app?.sourceDir = apk.path
        app?.publicSourceDir = apk.path
        val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.toList().orEmpty()
        }
        val installed = runCatching { pm.getPackageInfo(info.packageName, 0).versionName ?: "" }.getOrNull()
        return ApkInfo(
            label = app?.let { pm.getApplicationLabel(it).toString() } ?: info.packageName,
            icon = app?.let { runCatching { pm.getApplicationIcon(it) }.getOrNull() },
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong(),
            minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) app?.minSdkVersion else null,
            targetSdk = app?.targetSdkVersion,
            permissions = info.requestedPermissions?.toList().orEmpty().sorted(),
            signers = certs.map { sig ->
                MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString(":") { "%02X".format(it) }
            },
            installedVersion = installed,
        )
    }
}

/** Copies a non-local source into the viewer cache when an API needs a real file. */
internal object CacheCopy {
    private const val MAX_COPY = 512L * 1024 * 1024

    /** Returns the file and whether it is a temporary copy the caller must delete. */
    fun fileFor(context: Context, source: ViewerSource, suffix: String): Pair<File, Boolean> {
        source.localFile?.let { return it to false }
        if (source.size > MAX_COPY) throw IOException("file too large to open from here")
        val dir = File(context.cacheDir, "viewer").apply { mkdirs() }
        val f = File.createTempFile("view", suffix, dir)
        try {
            source.open().use { input -> f.outputStream().use { input.copyTo(it) } }
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        return f to true
    }
}
