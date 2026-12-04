#import <Foundation/Foundation.h>
#import <CoreVideo/CoreVideo.h>
#import <CoreMedia/CoreMedia.h>

NS_ASSUME_NONNULL_BEGIN

/// Thin Objective-C++ wrapper around the official NDI SDK sender.
///
/// The implementation is built only when NDI_SDK_ENABLED is defined. Without
/// the SDK this class still exists, reports `available == NO`, and every send
/// call is a no-op. CamLink never simulates an NDI output.
@interface PSNDISender : NSObject

@property (nonatomic, readonly, getter=isAvailable) BOOL available;
@property (nonatomic, readonly, copy) NSString *unavailableReason;
@property (nonatomic, readonly, getter=isRunning) BOOL running;
@property (nonatomic, readonly, copy, nullable) NSString *senderName;

/// Starts an NDI sender. On failure `error` describes whether the SDK is
/// missing, the runtime failed to initialize, or send_create failed.
- (BOOL)startWithName:(NSString *)name error:(NSError **)error;

- (void)stop;

/// Sends one BGRA video frame. Non-BGRA pixel buffers are converted through a
/// cached Core Image context. `timecode` is in NDI's 100 ns units.
- (void)sendVideoPixelBuffer:(nullable CVPixelBufferRef)pixelBuffer
                    timecode:(int64_t)timecode
          frameRateNumerator:(int32_t)numerator
        frameRateDenominator:(int32_t)denominator;

/// Sends one planar/interleaved float32 audio frame from an AVCapture audio
/// sample buffer. The camera output is configured as 48 kHz mono Float32.
- (void)sendAudioSampleBuffer:(CMSampleBufferRef)sampleBuffer;

@end

NS_ASSUME_NONNULL_END
