package dev.findex.agent

import dev.findex.agent.BatteryPolicy.Battery
import dev.findex.agent.BatteryPolicy.Memory
import dev.findex.agent.BatteryPolicy.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryPolicyTest {
    private val fresh = Memory(lastChargingLevel = null, belowMin = false)

    @Test
    fun minimumLevelHasHysteresis() {
        val s = Settings(onlyCharging = false, minEnabled = true, minLevel = 20, hysteresis = 5)
        val (r1, m1) = BatteryPolicy.decide(s, Battery(19, false), fresh)
        assertNotNull(r1)
        // 22 % is above the minimum but below the resume level.
        val (r2, m2) = BatteryPolicy.decide(s, Battery(22, false), m1)
        assertNotNull(r2)
        val (r3, m3) = BatteryPolicy.decide(s, Battery(25, false), m2)
        assertNull(r3)
        // Back above: 21 % is fine again until it drops below 20.
        assertNull(BatteryPolicy.decide(s, Battery(21, false), m3).first)
    }

    @Test
    fun chargingRuleAllowsADropAfterUnplugging() {
        val s = Settings(onlyCharging = true, minEnabled = false, minLevel = 20, hysteresis = 5)
        assertNotNull(BatteryPolicy.decide(s, Battery(80, false), fresh).first)
        val (r, m) = BatteryPolicy.decide(s, Battery(80, true), fresh)
        assertNull(r)
        assertNull(BatteryPolicy.decide(s, Battery(76, false), m).first)
        assertNotNull(BatteryPolicy.decide(s, Battery(74, false), m).first)
    }

    @Test
    fun bothRulesMustAllow() {
        val s = Settings(onlyCharging = true, minEnabled = true, minLevel = 30, hysteresis = 5)
        val (r, _) = BatteryPolicy.decide(s, Battery(10, true), fresh)
        assertEquals(true, r?.contains("battery 10 %"))
        assertNull(BatteryPolicy.decide(s, Battery(50, true), fresh).first)
    }
}
