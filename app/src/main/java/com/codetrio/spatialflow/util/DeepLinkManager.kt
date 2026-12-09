package com.codetrio.spatialflow.util

import android.net.Uri

internal object DeepLinkManager {
    private const val SHARE_HOST = "spatialflowshare.vercel.app"

    fun extractFromUri(uri: Uri): String? {
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null

        if ((scheme == "https" || scheme == "http") && (host == SHARE_HOST || host == "www.$SHARE_HOST")) {
            val pathSegments = uri.pathSegments
            if (pathSegments.size >= 2 && pathSegments[0] == "s") {
                return sanitizeShareId(pathSegments[1])
            }
            val queryId = uri.getQueryParameter("shareId") ?: uri.getQueryParameter("id")
            if (!queryId.isNullOrBlank()) {
                return sanitizeShareId(queryId)
            }
        }

        if (scheme == "lumen" || scheme == "spatialflow") {
            if (host == "song" || host == "share") {
                val pathSegments = uri.pathSegments
                val idFromPath = pathSegments.firstOrNull()
                if (!idFromPath.isNullOrBlank()) {
                    return sanitizeShareId(idFromPath)
                }
                val queryId = uri.getQueryParameter("shareId") ?: uri.getQueryParameter("id") ?: uri.getQueryParameter("v")
                if (!queryId.isNullOrBlank()) {
                    return sanitizeShareId(queryId)
                }
            }
        }

        return null
    }

    fun sanitizeShareId(raw: String): String? {
        val cleaned = raw.trim().trim('/')
        if (cleaned.length !in 3..64) return null
        for (i in 0 until cleaned.length) {
            val c = cleaned[i]
            if (c !in 'a'..'z' && c !in 'A'..'Z' && c !in '0'..'9' && c != '_' && c != '-') {
                return null
            }
        }
        return cleaned
    }
}
