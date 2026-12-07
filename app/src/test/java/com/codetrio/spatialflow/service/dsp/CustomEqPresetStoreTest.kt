package com.codetrio.spatialflow.service.dsp

import org.junit.Assert.*
import org.junit.Test

class CustomEqPresetStoreTest {
    private fun preset(name: String, gain: Float = 2f) = CustomEqPreset(name, -3f, List(10) { gain })
    @Test fun saveOverwriteRenameAndDeleteAreAtomic() {
        val memory = MemoryPreferences(); val store = CustomEqPresetStore(memory.api)
        assertTrue(store.save(preset(" Rock ")))
        assertEquals(listOf(preset("Rock")), CustomEqPresetStore(memory.api).list())
        assertTrue(store.save(preset("Rock", 4f))); assertEquals(1, store.list().size)
        assertTrue(store.rename("Rock", " Road ")); assertEquals("Road", store.list().single().name)
        assertTrue(store.save(preset("Other"))); assertFalse(store.rename("Road", "Other"))
        assertFalse(store.rename("absent", "x")); assertFalse(store.rename("Road", " "))
        assertTrue(store.delete("Road")); assertFalse(store.delete("Road"))
        assertEquals(5, memory.writes)
    }
    @Test fun capacityAllowsOverwriteButRejectsThirtyThirdPreset() {
        val store = CustomEqPresetStore(MemoryPreferences().api)
        repeat(32) { assertTrue(store.save(preset("p$it"))) }
        assertFalse(store.save(preset("overflow")))
        assertTrue(store.save(preset("p0", 5f))); assertEquals(32, store.list().size)
    }
    @Test fun sanitizesNamesBandsAndNonFiniteGains() {
        val store = CustomEqPresetStore(MemoryPreferences().api)
        assertFalse(store.save(preset(" ")))
        assertFalse(store.save(CustomEqPreset("short", 0f, listOf(1f))))
        assertTrue(store.save(CustomEqPreset("  A\nB  ", Float.NaN, List(10) { if (it == 0) Float.NaN else 99f })))
        val saved = store.list().single()
        assertEquals("AB", saved.name); assertEquals(0f, saved.preampDb, 0f)
        assertEquals(0f, saved.bandGainsDb[0], 0f); assertEquals(12f, saved.bandGainsDb[1], 0f)
        assertTrue(store.save(preset("x".repeat(100)))); assertEquals(48, store.list().last().name.length)
    }
    @Test fun malformedJsonAndInvalidEntriesRecoverWithoutLosingValidPresets() {
        val memory = MemoryPreferences(); val store = CustomEqPresetStore(memory.api)
        for (json in listOf("{broken", "null", "{}", "[null]", "[{\"name\":null}]", "[{\"name\":\"a\",\"bandGainsDb\":null}]")) {
            memory.values[CustomEqPresetStore.KEY] = json; assertTrue(store.list().isEmpty())
        }
        memory.values[CustomEqPresetStore.KEY] = true; assertTrue(store.list().isEmpty())
        assertTrue(store.save(preset("recovered"))); assertEquals(1, store.list().size)
        memory.values[CustomEqPresetStore.KEY] = (memory.values[CustomEqPresetStore.KEY] as String).dropLast(1) + ",null,{}]"
        assertEquals("recovered", store.list().single().name)
    }
}
