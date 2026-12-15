// SPDX-License-Identifier: GPL-3.0-only
#include "LiLoudness.h"
#include <math.h>
#include <stdlib.h>

// 30 minutes at ten overlapping measurement blocks a second.
#define MAX_BLOCKS 18000
#define PI 3.14159265358979323846
#define LUFS_OFFSET (-0.691)

typedef struct { double b0, b1, b2, a1, a2, z1, z2; } Biquad;

struct LiLoudness {
    double sampleRate;
    unsigned channels;
    Biquad shelf[2], highpass[2];
    size_t interval, frames, intervalFrames, intervals, count;
    size_t firstSignal, lastSignal;
    double peak, energy, recent[4], blocks[MAX_BLOCKS];
};

static Biquad shelf_coefficients(double rate) {
    // BS.1770 K-weighting pre-filter, generalized to the PCM sample rate.
    const double k = tan(PI * 1681.974450955533 / rate);
    const double q = 0.7071752369554196;
    const double high = pow(10.0, 3.99984385397 / 20.0);
    const double middle = pow(high, 0.4996667741545416);
    const double denominator = 1.0 + k / q + k * k;
    return (Biquad){
        (high + middle * k / q + k * k) / denominator,
        2.0 * (k * k - high) / denominator,
        (high - middle * k / q + k * k) / denominator,
        2.0 * (k * k - 1.0) / denominator,
        (1.0 - k / q + k * k) / denominator, 0, 0,
    };
}

static Biquad highpass_coefficients(double rate) {
    const double k = tan(PI * 38.13547087602444 / rate);
    const double q = 0.5003270373238773;
    const double denominator = 1.0 + k / q + k * k;
    return (Biquad){1, -2, 1, 2.0 * (k * k - 1.0) / denominator,
        (1.0 - k / q + k * k) / denominator, 0, 0};
}

static double filter(Biquad *filterState, double input) {
    const double output = input * filterState->b0 + filterState->z1;
    filterState->z1 = input * filterState->b1 - output * filterState->a1 + filterState->z2;
    filterState->z2 = input * filterState->b2 - output * filterState->a2;
    return output;
}

LiLoudness *li_loudness_create(double sampleRate, unsigned channels) {
    if (!isfinite(sampleRate) || sampleRate < 8000 || sampleRate > 192000 || channels < 1 || channels > 2) return NULL;
    LiLoudness *meter = calloc(1, sizeof(*meter));
    if (!meter) return NULL;
    meter->sampleRate = sampleRate;
    meter->channels = channels;
    meter->interval = (size_t)llround(sampleRate / 10.0);
    for (unsigned c = 0; c < channels; c++) {
        meter->shelf[c] = shelf_coefficients(sampleRate);
        meter->highpass[c] = highpass_coefficients(sampleRate);
    }
    return meter;
}

bool li_loudness_feed(LiLoudness *meter, const float *left, const float *right, size_t frames) {
    if (!meter || !left || (meter->channels == 2 && !right)) return false;
    for (size_t i = 0; i < frames; i++) {
        if (meter->frames >= meter->interval * MAX_BLOCKS) return false;
        meter->frames++;
        double level = 0;
        for (unsigned c = 0; c < meter->channels; c++) {
            double sample = c == 0 ? left[i] : right[i];
            if (!isfinite(sample)) return false;
            level = fmax(level, fabs(sample));
            double weighted = filter(&meter->highpass[c], filter(&meter->shelf[c], sample));
            meter->energy += weighted * weighted;
        }
        meter->peak = fmax(meter->peak, level);
        if (level >= 0.001) {
            if (!meter->firstSignal) meter->firstSignal = meter->frames;
            meter->lastSignal = meter->frames;
        }
        if (++meter->intervalFrames == meter->interval) {
            meter->recent[meter->intervals++ % 4] = meter->energy / meter->interval;
            meter->energy = 0;
            meter->intervalFrames = 0;
            if (meter->intervals >= 4) {
                double sum = 0;
                for (unsigned k = 0; k < 4; k++) sum += meter->recent[k];
                meter->blocks[meter->count++] = sum / 4.0;
            }
        }
    }
    return true;
}

bool li_loudness_result(const LiLoudness *meter, LiLoudnessResult *result) {
    if (!meter || !result || !meter->firstSignal) return false;
    // BS.1770 absolute gate at -70 LKFS, then a relative gate 10 LU below the
    // energy average of the blocks that survived the absolute gate.
    double absolute = pow(10.0, (-70.0 - LUFS_OFFSET) / 10.0);
    double sum = 0;
    size_t count = 0;
    for (size_t i = 0; i < meter->count; i++) {
        if (meter->blocks[i] >= absolute) { sum += meter->blocks[i]; count++; }
    }
    if (!count) return false;
    double threshold = fmax(absolute, sum / count / 10.0);
    sum = 0;
    count = 0;
    for (size_t i = 0; i < meter->count; i++) {
        if (meter->blocks[i] >= threshold) { sum += meter->blocks[i]; count++; }
    }
    if (!count) return false;
    *result = (LiLoudnessResult){LUFS_OFFSET + 10 * log10(sum / count), meter->peak,
        (meter->firstSignal - 1) / meter->sampleRate, (meter->frames - meter->lastSignal) / meter->sampleRate};
    return true;
}

void li_loudness_free(LiLoudness *meter) { free(meter); }
