package com.tomer629.supertom

import com.tomer629.supertom.model.*
import kotlin.test.*

class DeskBreakTest {
    @Test fun filtersCombineAndCatalogIsConsistent() {
        val all = DeskBreaks.all
        assertEquals(all.size, all.distinctBy { it.title }.size)
        for (routine in all) {
            assertEquals(routine.moves.size, routine.moves.distinctBy { it.name }.size)
            assertTrue(routine.moves.all { it.gear == Gear.NONE || it.gear == routine.gear })
        }
        assertEquals("Arm Pump", all.single { it.matches(5, Intensity.MEDIUM, Gear.DB, "Biceps") }.title)
        assertTrue(all.none { it.matches(1, Intensity.HIGH, Gear.BAND, null) })
    }

    @Test fun recommendationsConsiderReadinessAndMuscles() {
        fun pick(tier: Tier, planned: String = "", recent: String = "") =
            DeskBreaks.all.maxBy { it.preference(tier, setOf(planned), setOf(recent)) }
        assertEquals(Intensity.LIGHT, pick(Tier.RED).intensity)
        assertEquals(Intensity.HIGH, pick(Tier.GREEN).intensity)
        assertFalse("Neck" in pick(Tier.RED, "Neck").muscles)
        assertFalse("Quads" in pick(Tier.YELLOW, recent = "Quads").muscles)
    }
}
