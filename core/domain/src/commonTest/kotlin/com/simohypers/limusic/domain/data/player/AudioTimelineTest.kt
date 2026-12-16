// SPDX-License-Identifier: GPL-3.0-only
package com.simohypers.limusic.domain.data.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioTimelineTest {
    @Test fun prefersPreciseRenditionTimingWhenItAgreesWithTheCatalog() {
        assertEquals(120_420L, progressiveAacEndHintMs(120, 120_420))
        assertEquals(120_000L, progressiveAacEndHintMs(120, 240_000))
        assertEquals(120_420L, progressiveAacEndHintMs(null, 120_420))
        assertNull(progressiveAacEndHintMs(null, null))
    }

    @Test fun correctsOverlongProgressiveRenditions() {
        assertEquals(120_000L, correctedAudioEndMs(240_000, 120_000, 0))
        assertEquals(290_000L, correctedAudioEndMs(440_000, 290_000, 0))
    }

    @Test fun usesThePreciseAudioEndBeforeCatalogOrContainer() {
        assertEquals(291_420L, correctedAudioEndMs(440_000, 288_000, 291_420))
        assertNull(correctedAudioEndMs(291_420, 288_000, 291_420))
    }

    @Test fun offlineCannotCorrectWhenTrackAndItemShareTheSameOverlongTimeline() {
        // Both views of the same timestamp tables can include padding. Neither is decoded PCM.
        assertNull(correctedAudioEndMs(containerMs = 4_000, renditionMs = 0, audioTrackEndMs = 4_000))
        assertEquals(2_000L, correctedAudioEndMs(containerMs = 4_000, renditionMs = 0, audioTrackEndMs = 2_000))
    }

    @Test fun doesNotTrimNormalRoundingOrInferAnEndFromMissingMediaData() {
        assertNull(correctedAudioEndMs(120_050, 119_980, 0))
        assertNull(correctedAudioEndMs(120_000, 0, 0))
        assertNull(correctedAudioEndMs(0, 120_000, 0))
        assertNull(correctedAudioEndMs(117_000, 120_000, 0))
    }
}
