package com.codetrio.spatialflow.data.lastfm

import java.security.MessageDigest

object LastFmSigner {
    fun sign(parameters: Map<String, String>, apiSecret: String): String {
        val payload = buildString {
            parameters.toSortedMap().forEach { (key, value) ->
                if (key != "format" && key != "callback") append(key).append(value)
            }
            append(apiSecret)
        }
        return MessageDigest.getInstance("MD5").digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 255) }
    }
}
