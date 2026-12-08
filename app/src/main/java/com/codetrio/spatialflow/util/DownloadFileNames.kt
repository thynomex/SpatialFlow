package com.codetrio.spatialflow.util

/** Compiled once, shared by publication and the one-time legacy download migration. */
internal object DownloadFileNames {
    private val titlePatterns = listOf(
        "(?i)\\[official music video\\]", "(?i)\\(official music video\\)",
        "(?i)\\[official video\\]", "(?i)\\(official video\\)",
        "(?i)\\[lyrics\\]", "(?i)\\(lyrics\\)",
        "(?i)\\[lyric video\\]", "(?i)\\(lyric video\\)",
        "(?i)\\[official audio\\]", "(?i)\\(official audio\\)",
        "(?i)official music video", "(?i)official video", "(?i)lyric video",
        "(?i)\\[video\\]", "(?i)\\(video\\)",
        "(?i)\\[official release\\]", "(?i)\\(official release\\)"
    ).map(::Regex)
    private val albumPatterns = listOf(
        "(?i)\\s*\\((slowed|reverb|speed up|sped up|remix|slowed\\s*\\+\\s*reverb|slowed\\s*and\\s*reverb)\\)",
        "(?i)\\s*\\[(slowed|reverb|speed up|sped up|remix|slowed\\s*\\+\\s*reverb|slowed\\s*and\\s*reverb)\\]"
    ).map(::Regex)
    private val whitespace = Regex("\\s+")
    private val topic = Regex("(?i)\\s*-\\s*Topic")
    private val unsafeFilename = Regex("[^a-zA-Z0-9._\\s()\\[\\]-]")
    private val videoSuffix = Regex(""" \[([A-Za-z0-9_-]+)]\.(m4a|webm|ogg|opus|aac|mp3|flac)$""", RegexOption.IGNORE_CASE)
    private val extensions = listOf("m4a", "webm", "ogg", "opus", "aac", "mp3", "flac")

    fun cleanTitle(title: String): String = titlePatterns.fold(title) { clean, pattern -> clean.replace(pattern, "") }
        .trim().replace(whitespace, " ").removeSuffix("-").removeSuffix("/").trim()

    fun cleanArtist(artist: String): String = artist.replace(topic, "").trim().replace(whitespace, " ")

    fun cleanAlbum(title: String): String = albumPatterns.fold(cleanTitle(title)) { clean, pattern -> clean.replace(pattern, "") }
        .trim().replace(whitespace, " ")

    fun legacyNames(title: String, artist: String, videoId: String): List<String> {
        val base = "${cleanTitle(title)} - ${cleanArtist(artist)}"
        return (extensions.map { "$base [$videoId].$it" } + extensions.map { "$base.$it" })
            .flatMap { listOf(it.replace(unsafeFilename, "_"), it) }.distinct()
    }

    fun videoId(filename: String): String? = videoSuffix.find(filename)?.groupValues?.get(1)
    fun isAudio(filename: String): Boolean = filename.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in extensions
}
