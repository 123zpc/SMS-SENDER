package com.smsagent.ui

import com.smsagent.ui.HapticPatterns.HapticCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticPatternsTest {

    @Test
    fun allCuesDefineValidPrimitivesAndCrispShortWaveforms() {
        for (cue in HapticCue.values()) {
            assertTrue("${cue.name} must define at least one primitive", cue.primitives.isNotEmpty())
            for (step in cue.primitives) {
                assertTrue("${cue.name} scale out of range: ${step.scale}", step.scale in 0.05f..1.0f)
                assertTrue("${cue.name} delay must be >= 0: ${step.delayMs}", step.delayMs >= 0)
            }

            val wf = cue.waveform
            assertEquals("${cue.name} timings/amplitudes length mismatch", wf.timingsMs.size, wf.amplitudes.size)
            assertTrue("${cue.name} waveform must have at least one pulse", wf.timingsMs.size >= 2)
            for (i in wf.timingsMs.indices) {
                val amp = wf.amplitudes[i]
                assertTrue("${cue.name} amplitude out of range: $amp", amp in 0..255)
                if (amp > 0) {
                    assertTrue(
                        "${cue.name} active pulse ${wf.timingsMs[i]}ms exceeds 25ms crispness ceiling",
                        wf.timingsMs[i] in 1L..25L,
                    )
                }
            }
        }
    }

    @Test
    fun priorityCuesInterruptImmediatelyWhileDuplicatesCoalesce() {
        // High-priority result/commit cues always preempt low-priority press cues at 0ms elapsed
        assertTrue(HapticPatterns.shouldPlay(HapticCue.SELECT, nowMs = 100L, lastPlayedMs = 100L, lastPriority = HapticCue.PRESS.priority))
        assertTrue(HapticPatterns.shouldPlay(HapticCue.SUCCESS, nowMs = 100L, lastPlayedMs = 100L, lastPriority = HapticCue.PRESS.priority))
        assertTrue(HapticPatterns.shouldPlay(HapticCue.ERROR, nowMs = 100L, lastPlayedMs = 100L, lastPriority = HapticCue.TICK.priority))

        // Rapid duplicate ticks/detents coalesce within cooldown
        assertFalse(HapticPatterns.shouldPlay(HapticCue.DETENT, nowMs = 110L, lastPlayedMs = 100L, lastPriority = HapticCue.DETENT.priority))
        assertTrue(HapticPatterns.shouldPlay(HapticCue.DETENT, nowMs = 120L, lastPlayedMs = 100L, lastPriority = HapticCue.DETENT.priority))
        assertFalse(HapticPatterns.shouldPlay(HapticCue.TICK, nowMs = 115L, lastPlayedMs = 100L, lastPriority = HapticCue.TICK.priority))
        assertTrue(HapticPatterns.shouldPlay(HapticCue.TICK, nowMs = 124L, lastPlayedMs = 100L, lastPriority = HapticCue.TICK.priority))

        // Cold start and negative clock skew always allow playback
        assertTrue(HapticPatterns.shouldPlay(HapticCue.PRESS, nowMs = 50L, lastPlayedMs = 0L, lastPriority = 0))
        assertTrue(HapticPatterns.shouldPlay(HapticCue.PRESS, nowMs = 50L, lastPlayedMs = 100L, lastPriority = 3))
    }
}
