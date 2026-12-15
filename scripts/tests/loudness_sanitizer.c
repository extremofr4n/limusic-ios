#include "LiLoudness.h"
#include <assert.h>
#include <math.h>

int main(void) {
    LiLoudnessResult result;
    assert(!li_loudness_create(-1, 2));
    assert(!li_loudness_create(48000, 3));
    LiLoudness *mono = li_loudness_create(48000, 1);
    float samples[480] = {0};
    for (unsigned j = 0; j < 5; j++) assert(li_loudness_feed(mono, samples, 0, 480));
    assert(!li_loudness_result(mono, &result));
    li_loudness_free(mono);

    LiLoudness *stereo = li_loudness_create(8000, 2);
    for (unsigned i = 0; i < 480; i++) samples[i] = (float)sin(i * 0.7853981634) * 0.1f;
    assert(!li_loudness_feed(stereo, samples, 0, 480));
    for (unsigned j = 0; j < 30000; j++) assert(li_loudness_feed(stereo, samples, samples, 480));
    assert(li_loudness_result(stereo, &result));
    assert(!li_loudness_feed(stereo, samples, samples, 1));
    li_loudness_free(stereo);
    return 0;
}
