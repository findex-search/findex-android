package dev.findex.agent

import dev.findex.agent.BatteryPolicy.Battery
import dev.findex.agent.BatteryPolicy.Memory
import dev.findex.agent.BatteryPolicy.Settings
import dev.findex.agent.BatteryPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryPolicyTest {
    private val fresh = Memory(chargingSince = null, unpluggedSince = null, belowMin = false)
    private val min = 60_000L

    @Test
    fun minimumLevelHasAResumeMargin() {
        val s = Settings(false, 10, 5, minEnabled = true, minLevel = 20, resumeMargin = 5)
        val (v1, m1) = BatteryPolicy.decide(s, Battery(19, false), fresh, 0, false)
        assertTrue(v1 is Verdict.Stop)
        val (v2, m2) = BatteryPolicy.decide(s, Battery(22, false), m1, 0, false)
        assertTrue(v2 is Verdict.Stop)
        val (v3, m3) = BatteryPolicy.decide(s, Battery(25, false), m2, 0, false)
        assertEquals(Verdict.Go, v3)
        assertEquals(Verdict.Go, BatteryPolicy.decide(s, Battery(21, false), m3, 0, false).first)
    }

    @Test
    fun chargingMustLastBeforeStarting() {
        val s = Settings(true, plugDelayMin = 10, unplugGraceMin = 5, minEnabled = false, minLevel = 20, resumeMargin = 5)
        assertTrue(BatteryPolicy.decide(s, Battery(80, false), fresh, 0, false).first is Verdict.Stop)
        val (v, m) = BatteryPolicy.decide(s, Battery(80, true), fresh, 0, false)
        assertEquals(10 * min, (v as Verdict.Wait).ms)
        // Replugging restarts the wait.
        val (_, unplugged) = BatteryPolicy.decide(s, Battery(80, false), m, 4 * min, false)
        val (v2, m2) = BatteryPolicy.decide(s, Battery(80, true), unplugged, 5 * min, false)
        assertEquals(10 * min, (v2 as Verdict.Wait).ms)
        assertEquals(Verdict.Go, BatteryPolicy.decide(s, Battery(80, true), m2, 15 * min, false).first)
    }

    @Test
    fun unpluggingStopsARunningSyncOnlyAfterTheGrace() {
        val s = Settings(true, plugDelayMin = 10, unplugGraceMin = 5, minEnabled = false, minLevel = 20, resumeMargin = 5)
        val (_, charging) = BatteryPolicy.decide(s, Battery(80, true), fresh, 0, false)
        val (v1, m1) = BatteryPolicy.decide(s, Battery(80, false), charging, 20 * min, true)
        assertEquals(Verdict.Go, v1)
        assertEquals(Verdict.Go, BatteryPolicy.decide(s, Battery(80, false), m1, 24 * min, true).first)
        assertTrue(BatteryPolicy.decide(s, Battery(80, false), m1, 26 * min, true).first is Verdict.Stop)
        // A new sync doesn't start on battery at all.
        assertTrue(BatteryPolicy.decide(s, Battery(80, false), m1, 21 * min, false).first is Verdict.Stop)
    }

    @Test
    fun bothRulesMustAllow() {
        val s = Settings(true, plugDelayMin = 0, unplugGraceMin = 5, minEnabled = true, minLevel = 30, resumeMargin = 5)
        assertTrue(BatteryPolicy.decide(s, Battery(10, true), fresh, 0, false).first is Verdict.Stop)
        assertEquals(Verdict.Go, BatteryPolicy.decide(s, Battery(50, true), fresh, 0, false).first)
    }
}
