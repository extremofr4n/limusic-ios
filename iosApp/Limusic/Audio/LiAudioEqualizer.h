// SPDX-License-Identifier: GPL-3.0-only
#import <AVFoundation/AVFoundation.h>
NS_ASSUME_NONNULL_BEGIN
@interface LiAudioEqualizer : NSObject
+ (void)applyToItem:(AVPlayerItem *)item bands:(NSString *)csv preamp:(double)preamp
          callback:(void (^)(NSString * _Nullable))callback NS_SWIFT_NAME(apply(to:bands:preamp:callback:));
+ (unsigned long long)processedFramesForItem:(AVPlayerItem *)item NS_SWIFT_NAME(processedFrames(for:));
+ (void)detachItem:(AVPlayerItem *)item NS_SWIFT_NAME(detach(_:));
@end
NS_ASSUME_NONNULL_END
