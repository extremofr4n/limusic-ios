// SPDX-License-Identifier: GPL-3.0-only
#import <AVFoundation/AVFoundation.h>

NS_ASSUME_NONNULL_BEGIN

/// Counts decoded PCM and forwards it untouched. Linked only into IntegratedNativeTests.
@interface AudioPreflightTap : NSObject
@property(nonatomic, readonly) uint64_t frames;
@property(nonatomic, readonly) OSStatus sourceStatus;
- (OSStatus)attachToItem:(AVPlayerItem *)item track:(AVAssetTrack *)track
    NS_SWIFT_NAME(attach(to:track:));
@end

NS_ASSUME_NONNULL_END
