package com.mcleod.soundfinder

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SensitivityMapTest {

    @Test fun middle_matchesOriginalWhistleTuning() {
        assertEquals(-50.0, SensitivityMap.whistleMinLevelDb(0.5), 1e-9)
        assertEquals(0.45, SensitivityMap.whistleMinTonality(0.5), 1e-9)
    }

    @Test fun clapEnds_matchOldLowNormalHighButtons() {
        assertEquals(20.0, SensitivityMap.clapRiseDb(0.0), 1e-9)
        assertEquals(-25.0, SensitivityMap.clapMinLevelDb(0.0), 1e-9)
        assertEquals(15.0, SensitivityMap.clapRiseDb(0.5), 1e-9)
        assertEquals(-35.0, SensitivityMap.clapMinLevelDb(0.5), 1e-9)
        assertEquals(10.0, SensitivityMap.clapRiseDb(1.0), 1e-9)
        assertEquals(-45.0, SensitivityMap.clapMinLevelDb(1.0), 1e-9)
    }

    @Test fun outOfRange_isClamped() {
        assertEquals(SensitivityMap.whistleMinLevelDb(1.0), SensitivityMap.whistleMinLevelDb(5.0), 1e-9)
        assertEquals(SensitivityMap.clapRiseDb(0.0), SensitivityMap.clapRiseDb(-1.0), 1e-9)
    }

    @Test fun faintWhistle_heardOnlyAtHighSensitivity() {
        // ~-55 dBFS: below the default -50 line, above the maximum-sensitivity -60 line
        fun hits(s: Double): Int {
            val d = SensitivityMap.whistleDetector(s, 16_000, 1024)
            val buf = ShortArray(1024)
            var hits = 0
            var i = 0
            while (i + 1024 <= 16_000) {
                for (k in 0 until 1024) buf[k] = (0.0018 * sin(2 * PI * 2000.0 * (i + k) / 16_000) * 32767).toInt().toShort()
                if (d.process(buf, 1024)) hits++
                i += 1024
            }
            return hits
        }
        assertEquals(0, hits(0.0))
        assertEquals(0, hits(0.5))
        assertEquals(1, hits(1.0))
    }
}
