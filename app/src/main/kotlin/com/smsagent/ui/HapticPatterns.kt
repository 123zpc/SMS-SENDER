package com.smsagent.ui

/**
 * Pure-JVM tactile choreography inspired by Duolingo / Apple Taptic Engine linear-motor craft.
 *
 * Each cue pairs:
 * - An Android 11+/12+ [VibrationEffect.Composition] primitive sequence (primary + graceful fallback)
 * - A crisp, short-pulse amplitude-modulated waveform (every pulse <= 25ms, never a flat buzz)
 * - A priority & cooldown policy so ultra-light press cues never block decisive commit/result cues
 */
object HapticPatterns {

    enum class PrimitiveKind {
        CLICK,
        TICK,
        LOW_TICK,
        THUD,
        QUICK_RISE,
        QUICK_FALL,
    }

    data class PrimitiveStep(
        val primary: PrimitiveKind,
        val fallback: PrimitiveKind,
        val scale: Float,
        val delayMs: Int = 0,
    )

    class WaveformSpec(
        val timingsMs: LongArray,
        val amplitudes: IntArray,
    )

    enum class HapticCue(
        val priority: Int,
        val cooldownMs: Long,
        val primitives: List<PrimitiveStep>,
        val waveform: WaveformSpec,
        val isMultiBeat: Boolean,
    ) {
        /** Ultra-light mechanical key depress on ACTION_DOWN. */
        PRESS(
            priority = 1,
            cooldownMs = 18L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.LOW_TICK, PrimitiveKind.TICK, 0.28f),
            ),
            waveform = WaveformSpec(longArrayOf(0, 6), intArrayOf(0, 85)),
            isMultiBeat = false,
        ),

        /** Fine watch-gear detent when crossing tabs, selecting chips, or toggling list checkboxes. */
        DETENT(
            priority = 1,
            cooldownMs = 18L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.LOW_TICK, PrimitiveKind.TICK, 0.38f),
            ),
            waveform = WaveformSpec(longArrayOf(0, 7), intArrayOf(0, 105)),
            isMultiBeat = false,
        ),

        /** Soft rubber-band wall bump when dragging past the edge of a control. */
        EDGE_BUMP(
            priority = 1,
            cooldownMs = 80L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.THUD, PrimitiveKind.LOW_TICK, 0.36f),
            ),
            waveform = WaveformSpec(longArrayOf(0, 10), intArrayOf(0, 110)),
            isMultiBeat = false,
        ),

        /** Crisp standard tap for buttons, info icons, and secondary controls. */
        TICK(
            priority = 2,
            cooldownMs = 24L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.TICK, PrimitiveKind.CLICK, 0.48f),
            ),
            waveform = WaveformSpec(longArrayOf(0, 8), intArrayOf(0, 135)),
            isMultiBeat = false,
        ),

        /** Clean elastic landing pop when committing a tab switch or selection. */
        SELECT(
            priority = 2,
            cooldownMs = 24L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.CLICK, PrimitiveKind.TICK, 0.58f),
            ),
            waveform = WaveformSpec(longArrayOf(0, 10), intArrayOf(0, 175)),
            isMultiBeat = false,
        ),

        /** Ascending mechanical click for switching a toggle ON. */
        TOGGLE_ON(
            priority = 2,
            cooldownMs = 28L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.QUICK_RISE, PrimitiveKind.TICK, 0.42f, delayMs = 0),
                PrimitiveStep(PrimitiveKind.CLICK, PrimitiveKind.CLICK, 0.62f, delayMs = 14),
            ),
            waveform = WaveformSpec(longArrayOf(0, 7, 22, 12), intArrayOf(0, 115, 0, 185)),
            isMultiBeat = true,
        ),

        /** Soft settling release for switching a toggle OFF. */
        TOGGLE_OFF(
            priority = 2,
            cooldownMs = 28L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.CLICK, PrimitiveKind.CLICK, 0.46f, delayMs = 0),
                PrimitiveStep(PrimitiveKind.QUICK_FALL, PrimitiveKind.TICK, 0.30f, delayMs = 14),
            ),
            waveform = WaveformSpec(longArrayOf(0, 10, 20, 7), intArrayOf(0, 165, 0, 95)),
            isMultiBeat = true,
        ),

        /** Rising confirmation pop for long-press previews and dialog commits. */
        CONFIRM(
            priority = 2,
            cooldownMs = 30L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.QUICK_RISE, PrimitiveKind.CLICK, 0.48f, delayMs = 0),
                PrimitiveStep(PrimitiveKind.CLICK, PrimitiveKind.CLICK, 0.74f, delayMs = 12),
            ),
            waveform = WaveformSpec(longArrayOf(0, 8, 16, 13), intArrayOf(0, 130, 0, 200)),
            isMultiBeat = true,
        ),

        /** Weighted double-beat confirmation for destructive actions (clear logs/script). */
        DESTRUCTIVE(
            priority = 3,
            cooldownMs = 40L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.THUD, PrimitiveKind.CLICK, 0.78f, delayMs = 0),
                PrimitiveStep(PrimitiveKind.CLICK, PrimitiveKind.CLICK, 0.56f, delayMs = 22),
            ),
            waveform = WaveformSpec(longArrayOf(0, 16, 24, 10), intArrayOf(0, 225, 0, 160)),
            isMultiBeat = true,
        ),

        /** Duolingo-style ascending 3-beat celebratory cadence on success. */
        SUCCESS(
            priority = 3,
            cooldownMs = 40L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.TICK, PrimitiveKind.TICK, 0.42f, delayMs = 0),
                PrimitiveStep(PrimitiveKind.QUICK_RISE, PrimitiveKind.TICK, 0.62f, delayMs = 48),
                PrimitiveStep(PrimitiveKind.CLICK, PrimitiveKind.CLICK, 0.92f, delayMs = 16),
            ),
            waveform = WaveformSpec(
                longArrayOf(0, 8, 45, 10, 26, 15),
                intArrayOf(0, 120, 0, 170, 0, 235),
            ),
            isMultiBeat = true,
        ),

        /** Duolingo-style crisp double low thud on validation or forwarding errors. */
        ERROR(
            priority = 3,
            cooldownMs = 40L,
            primitives = listOf(
                PrimitiveStep(PrimitiveKind.THUD, PrimitiveKind.CLICK, 0.72f, delayMs = 0),
                PrimitiveStep(PrimitiveKind.THUD, PrimitiveKind.CLICK, 0.95f, delayMs = 68),
            ),
            waveform = WaveformSpec(longArrayOf(0, 14, 62, 18), intArrayOf(0, 185, 0, 235)),
            isMultiBeat = true,
        ),
    }

    /**
     * Higher-priority cues (e.g. SELECT/SUCCESS/ERROR after PRESS) always interrupt immediately.
     * Equal or lower priority cues are coalesced within [HapticCue.cooldownMs].
     */
    fun shouldPlay(
        cue: HapticCue,
        nowMs: Long,
        lastPlayedMs: Long,
        lastPriority: Int,
    ): Boolean {
        if (lastPlayedMs <= 0L) return true
        val elapsed = nowMs - lastPlayedMs
        if (elapsed < 0L) return true
        if (cue.priority > lastPriority) return true
        return elapsed >= cue.cooldownMs
    }
}
