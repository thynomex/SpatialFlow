package com.codetrio.spatialflow.data.lyrics

/**
 * Unified result from any lyrics' provider.
 * Carries the raw lyrics content plus match quality metadata.
 */
data class LyricsResult(
    var syncedLyrics: String? = null,
    var plainLyrics: String? = null,
    var providerName: String? = null,
    var confidence: Float = 0f,
    var isSynced: Boolean = false,
    var isWordByWord: Boolean = false,
    var isInstrumental: Boolean = false,
    var matchedTitle: String? = null,
    var matchedArtist: String? = null,
    var matchedAlbum: String? = null,
    var matchedDuration: Float = 0f,
    var fetchTimestamp: Long = System.currentTimeMillis()
) {
    // Shared by provider, winner and L1-cache callbacks; never serialized to disk.
    @Transient
    @Volatile
    var parsedLines: List<LyricLine>? = null
        private set

    @Transient
    private var parsedContent: String? = null

    /** Called on a provider/cache worker before publishing this result to Main. */
    @Synchronized
    internal fun prepareParsedLines(
        parse: (String?) -> LrcParser.ParsedLyrics = { LrcParser.parseWithTiming(it) }
    ): LyricsResult {
        val content = syncedLyrics
        if (parsedLines != null && parsedContent == content) return this
        if (content.isNullOrBlank()) {
            isSynced = false
            isWordByWord = false
            parsedContent = content
            parsedLines = emptyList()
            return this
        }
        val parsed = parse(content)
        isSynced = parsed.isSynced
        isWordByWord = parsed.isSynced && parsed.lines.any { it.isWordByWord && it.words.isNotEmpty() }
        parsedContent = content
        parsedLines = parsed.lines
        return this
    }

    /**
     * Returns true if this result has any usable lyrics content.
     */
    fun hasLyrics(): Boolean {
        return !syncedLyrics.isNullOrEmpty() || !plainLyrics.isNullOrEmpty()
    }

    fun setMatchedAlbum(matchedAlbum: String?): LyricsResult {
        this.matchedAlbum = matchedAlbum
        return this
    }

    // ===== Builder Setters for backward compatibility =====

    fun setSyncedLyrics(syncedLyrics: String?): LyricsResult {
        if (this.syncedLyrics == syncedLyrics && parsedLines != null) return this
        this.syncedLyrics = syncedLyrics
        parsedLines = null
        parsedContent = null
        prepareParsedLines()
        return this
    }

    fun setPlainLyrics(plainLyrics: String?): LyricsResult {
        this.plainLyrics = plainLyrics
        return this
    }

    fun setProviderName(providerName: String?): LyricsResult {
        this.providerName = providerName
        return this
    }

    fun setWordByWord(wordByWord: Boolean): LyricsResult {
        this.isWordByWord = parsedLines?.let { lines ->
            isSynced && lines.any { it.isWordByWord && it.words.isNotEmpty() }
        } ?: wordByWord
        return this
    }

    fun setMatchedTitle(matchedTitle: String?): LyricsResult {
        this.matchedTitle = matchedTitle
        return this
    }

    fun setMatchedArtist(matchedArtist: String?): LyricsResult {
        this.matchedArtist = matchedArtist
        return this
    }

    fun setMatchedDuration(matchedDuration: Float): LyricsResult {
        this.matchedDuration = matchedDuration
        return this
    }

    /**
     * Converts this result to a legacy LrcLibResponse for backward compatibility.
     */
    fun toLrcLibResponse(): LrcLibResponse {
        return LrcLibResponse(
            id = 0,
            name = this.matchedTitle,
            artistName = this.matchedArtist,
            albumName = null,
            duration = this.matchedDuration,
            instrumental = this.isInstrumental,
            plainLyrics = this.plainLyrics,
            syncedLyrics = this.syncedLyrics
        )
    }

    override fun toString(): String {
        return "LyricsResult(provider='$providerName', confidence=$confidence, synced=$isSynced, wordByWord=$isWordByWord, instrumental=$isInstrumental, hasLyrics=${hasLyrics()})"
    }
}
