package com.github.updatemanager.core.apk

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Build
import com.github.updatemanager.core.model.InstalledApp
import java.security.MessageDigest

object ApkSignatures {

    fun sha256(info: PackageInfo): String? {
        val signatures: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo: SigningInfo? = info.signingInfo
            if (signingInfo == null) null
            else if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        val first = signatures?.firstOrNull() ?: return null
        return sha256Hex(first.toByteArray())
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun formatForDisplay(sha256: String?): String {
        if (sha256.isNullOrBlank()) return "未知"
        val normalized = sha256.uppercase()
        return normalized.chunked(2).joinToString(":") { it }.take(59) + (if (normalized.length > 2) "…" else "")
    }
}
