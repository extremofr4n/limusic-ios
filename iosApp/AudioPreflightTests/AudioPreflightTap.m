// SPDX-License-Identifier: GPL-3.0-only
#import "AudioPreflightTap.h"
#import <MediaToolbox/MediaToolbox.h>
#include <stdatomic.h>
#include <stdlib.h>

typedef struct {
    _Atomic uint64_t frames;
    _Atomic OSStatus sourceStatus;
} PreflightCounters;

static void TapInit(MTAudioProcessingTapRef tap, void *clientInfo, void **storage) {
    *storage = clientInfo;
}

static void TapFinalize(MTAudioProcessingTapRef tap) {
    free(MTAudioProcessingTapGetStorage(tap));
}

static void TapProcess(MTAudioProcessingTapRef tap, CMItemCount requested,
                       MTAudioProcessingTapFlags flags, AudioBufferList *buffers,
                       CMItemCount *produced, MTAudioProcessingTapFlags *outputFlags) {
    PreflightCounters *counters = MTAudioProcessingTapGetStorage(tap);
    OSStatus status = MTAudioProcessingTapGetSourceAudio(tap, requested, buffers, outputFlags, NULL, produced);
    if (status != noErr) {
        *produced = 0;
        atomic_store_explicit(&counters->sourceStatus, status, memory_order_relaxed);
    } else if (*produced > 0) {
        atomic_fetch_add_explicit(&counters->frames, (uint64_t)*produced, memory_order_relaxed);
    }
}

@implementation AudioPreflightTap {
    MTAudioProcessingTapRef _tap;
}

- (void)dealloc {
    if (_tap) CFRelease(_tap);
}

- (uint64_t)frames {
    PreflightCounters *counters = _tap ? MTAudioProcessingTapGetStorage(_tap) : NULL;
    return counters ? atomic_load_explicit(&counters->frames, memory_order_relaxed) : 0;
}

- (OSStatus)sourceStatus {
    PreflightCounters *counters = _tap ? MTAudioProcessingTapGetStorage(_tap) : NULL;
    return counters ? atomic_load_explicit(&counters->sourceStatus, memory_order_relaxed) : noErr;
}

- (OSStatus)attachToItem:(AVPlayerItem *)item track:(AVAssetTrack *)track {
    PreflightCounters *counters = malloc(sizeof(*counters));
    if (!counters) return -108; // memFullErr
    atomic_init(&counters->frames, 0);
    atomic_init(&counters->sourceStatus, noErr);
    MTAudioProcessingTapCallbacks callbacks = {
        kMTAudioProcessingTapCallbacksVersion_0, counters, TapInit, TapFinalize, NULL, NULL, TapProcess
    };
    OSStatus status = MTAudioProcessingTapCreate(kCFAllocatorDefault, &callbacks,
                                                kMTAudioProcessingTapCreationFlag_PostEffects, &_tap);
    if (status != noErr) {
        free(counters);
        return status;
    }

    AVMutableAudioMixInputParameters *parameters = [AVMutableAudioMixInputParameters audioMixInputParametersWithTrack:track];
    parameters.audioTapProcessor = _tap;
    AVMutableAudioMix *mix = [AVMutableAudioMix audioMix];
    mix.inputParameters = @[parameters];
    item.audioMix = mix;
    return noErr;
}
@end
