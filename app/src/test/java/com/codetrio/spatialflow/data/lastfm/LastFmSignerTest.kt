package com.codetrio.spatialflow.data.lastfm

import org.junit.Assert.*
import org.junit.Test

class LastFmSignerTest {
    @Test fun exactEmptyAndAbcMd5Vectors() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", LastFmSigner.sign(emptyMap(), ""))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", LastFmSigner.sign(mapOf("a" to "b"), "c"))
    }
    @Test fun sortsParameterNamesRegardlessOfInsertionOrder() {
        val parameters = linkedMapOf("z" to "9", "b" to "2", "a" to "1")
        assertEquals("b1c8ca72971124f2e6e4b8e4f833944c", LastFmSigner.sign(parameters, "shared"))
        assertEquals(LastFmSigner.sign(parameters, "shared"), LastFmSigner.sign(parameters.toSortedMap(), "shared"))
    }
    @Test fun excludesFormatAndCallback() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", LastFmSigner.sign(mapOf("a" to "b", "format" to "json", "callback" to "ignored"), "c"))
    }
    @Test fun signsUtf8RatherThanEscapedFormValues() {
        assertEquals("b6fb222adc08eddf61c9e5634589cea5", LastFmSigner.sign(mapOf("track" to "Jóga", "artist" to "Björk"), "雪"))
    }
    @Test fun bracketedBatchIndexesSortLexicographicallyNotNumerically() {
        assertEquals("bd3b0ab3d843b9c11444c0cf564b077f", LastFmSigner.sign(mapOf("artist[1]" to "B", "artist[10]" to "C", "artist[0]" to "A"), "test-secret"))
    }
    @Test fun signingDoesNotMutateInput() {
        val values = linkedMapOf("a" to "b", "format" to "json")
        LastFmSigner.sign(values, "c")
        assertEquals(linkedMapOf("a" to "b", "format" to "json"), values)
    }
}
