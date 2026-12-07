package com.codetrio.spatialflow.data.innertube

/** Transport metadata is cheap to parse; the signature and n parameter are resolved on selection. */
internal data class PlayerFormatCandidate(
    val stream: StreamData,
    val signature: String? = null,
    val signatureParameter: String = "sig"
)

internal data class ParsedPlayerCandidates(
    val player: PlayerResult,
    val formats: List<PlayerFormatCandidate>
)
