#ifndef LI_LOUDNESS_H
#define LI_LOUDNESS_H
#include <stdbool.h>
#include <stddef.h>

typedef struct LiLoudness LiLoudness;

typedef struct {
    double integratedLUFS;
    double samplePeak;
    double leadingSilenceSeconds;
    double trailingSilenceSeconds;
} LiLoudnessResult;

LiLoudness *li_loudness_create(double sampleRate, unsigned channels);
bool li_loudness_feed(LiLoudness *meter, const float *left, const float *right, size_t frames);
bool li_loudness_result(const LiLoudness *meter, LiLoudnessResult *result);
void li_loudness_free(LiLoudness *meter);
#endif
