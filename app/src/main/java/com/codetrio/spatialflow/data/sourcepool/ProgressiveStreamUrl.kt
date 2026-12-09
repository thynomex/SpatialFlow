package com.codetrio.spatialflow.data.sourcepool

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun progressiveHttpsUrl(value: String?): HttpUrl? = value?.toHttpUrlOrNull()?.takeIf { url ->
    url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.host.contains('.') &&
        !url.encodedPath.endsWith(".mpd", ignoreCase = true) && !url.encodedPath.endsWith(".m3u8", ignoreCase = true)
}
