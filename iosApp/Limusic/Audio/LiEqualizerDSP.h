/* SPDX-License-Identifier: GPL-3.0-only
 * Ported from the extremofr4n/limusic-ios fork of this project, with thanks to Francisco.
 * Ten-band peaking filters follow Limusic Android EqualizerAudioProcessor and RBJ's cookbook.
 * Volume stabilization follows Limusic Android LoudnessAudioProcessor: a linear song gain in
 * `LiEQSetLoudness`, never above 1, applied before the equalizer and ramped over 50 ms when it
 * changes within a song. A new stream takes its gain at once.
 */
#ifndef LI_EQUALIZER_DSP_H
#define LI_EQUALIZER_DSP_H
#include <stddef.h>
#include <stdint.h>
typedef struct LiEqualizerDSP LiEqualizerDSP;
LiEqualizerDSP *LiEQCreate(void);
void LiEQRetain(LiEqualizerDSP *dsp);
void LiEQRelease(LiEqualizerDSP *dsp);
void LiEQConfigure(LiEqualizerDSP *dsp, const double gains[10], double preamp);
/* Linear loudness gain (1 = unchanged, values above 1 are clamped). Read at the start of every
 * buffer, independent of the equalizer revision, so toggling normalization applies mid-song
 * without rebuilding filters. */
void LiEQSetLoudness(LiEqualizerDSP *dsp, double gain);
int LiEQPrepare(LiEqualizerDSP *dsp, double rate, unsigned channels);
void LiEQReset(LiEqualizerDSP *dsp);
/* Single-sample entry point kept for the portable DSP tests (equalizer + preamp only). */
float LiEQSample(LiEqualizerDSP *dsp, float value, unsigned channel);
/* Frame-major processing: loudness gain, then preamp and equalizer, in place on `channels` samples
 * (must match the prepared channel count). */
void LiEQProcessFrame(LiEqualizerDSP *dsp, float *frame, unsigned channels);
void LiEQBeginBuffer(LiEqualizerDSP *dsp);
void LiEQCountFrames(LiEqualizerDSP *dsp, uint64_t frames);
uint64_t LiEQFrames(LiEqualizerDSP *dsp);
int LiEQStatus(LiEqualizerDSP *dsp);
void LiEQSetUnsupported(LiEqualizerDSP *dsp);
#endif
