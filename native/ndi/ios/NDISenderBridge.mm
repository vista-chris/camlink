#import "NDISenderBridge.h"
#import <CoreImage/CoreImage.h>
#import <ImageIO/ImageIO.h>

#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
#import <Processing.NDI.Lib.h>
#endif

static NSString *const PSNDIErrorDomain = @"studio.camlink.ndi";

#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
static BOOL PSNDIRuntimeInitialized = NO;
static CIContext *PSNDIContext = nil;
static dispatch_once_t PSNDIContextOnce;
#endif

@implementation PSNDISender {
    NSString *_senderName;
    BOOL _running;
#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
    NDIlib_send_instance_t _sender;
#endif
}

- (instancetype)init {
    self = [super init];
    if (self) {
        _running = NO;
    }
    return self;
}

- (void)dealloc {
    [self stop];
}

- (BOOL)isAvailable {
#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
    return YES;
#else
    return NO;
#endif
}

- (NSString *)unavailableReason {
#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
    return @"NDI SDK linked";
#else
    return @"NDI SDK not linked. Build with NDI_SDK_ENABLED and the official NDI SDK. See native/ndi/ios/README.md.";
#endif
}

- (BOOL)isRunning {
    return _running;
}

- (NSString *)senderName {
    return _senderName;
}

- (BOOL)startWithName:(NSString *)name error:(NSError **)error {
#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
    @synchronized (self) {
        if (_running && _sender != NULL) {
            return YES;
        }

        if (!PSNDIRuntimeInitialized) {
            if (!NDIlib_initialize()) {
                if (error) {
                    *error = [NSError errorWithDomain:PSNDIErrorDomain
                                                 code:1
                                             userInfo:@{NSLocalizedDescriptionKey: @"The NDI runtime could not be initialized on this device."}];
                }
                return NO;
            }
            PSNDIRuntimeInitialized = YES;
        }

        NDIlib_send_create_t description;
        memset(&description, 0, sizeof(description));
        description.p_ndi_name = name.UTF8String;
        description.p_groups = NULL;
        description.clock_video = true;
        description.clock_audio = true;

        _sender = NDIlib_send_create(&description);
        if (_sender == NULL) {
            if (error) {
                *error = [NSError errorWithDomain:PSNDIErrorDomain
                                             code:2
                                         userInfo:@{NSLocalizedDescriptionKey: @"NDIlib_send_create failed. Check the SDK runtime and local-network permission."}];
            }
            return NO;
        }

        _senderName = [name copy];
        _running = YES;
        return YES;
    }
#else
    if (error) {
        *error = [NSError errorWithDomain:PSNDIErrorDomain
                                     code:404
                                 userInfo:@{NSLocalizedDescriptionKey: @"This build was compiled without NDI_SDK_ENABLED."}];
    }
    return NO;
#endif
}

- (void)stop {
    @synchronized (self) {
#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
        if (_sender != NULL) {
            NDIlib_send_destroy(_sender);
            _sender = NULL;
        }
#endif
        _running = NO;
    }
}

- (void)sendVideoPixelBuffer:(CVPixelBufferRef)pixelBuffer
                    timecode:(int64_t)timecode
          frameRateNumerator:(int32_t)numerator
        frameRateDenominator:(int32_t)denominator {
    if (pixelBuffer == NULL) {
        return;
    }

#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
    @synchronized (self) {
        if (!_running || _sender == NULL) {
            return;
        }

        const OSType pixelFormat = CVPixelBufferGetPixelFormatType(pixelBuffer);
        if (pixelFormat == kCVPixelFormatType_32BGRA) {
            if (CVPixelBufferLockBaseAddress(pixelBuffer, kCVPixelBufferLock_ReadOnly) != kCVReturnSuccess) {
                return;
            }
            const size_t width = CVPixelBufferGetWidth(pixelBuffer);
            const size_t height = CVPixelBufferGetHeight(pixelBuffer);
            uint8_t *base = (uint8_t *)CVPixelBufferGetBaseAddress(pixelBuffer);
            const size_t stride = CVPixelBufferGetBytesPerRow(pixelBuffer);

            NDIlib_video_frame_v2_t frame;
            memset(&frame, 0, sizeof(frame));
            frame.xres = (int)width;
            frame.yres = (int)height;
            frame.FourCC = NDIlib_FourCC_video_type_BGRA;
            frame.frame_rate_N = numerator > 0 ? numerator : 30;
            frame.frame_rate_D = denominator > 0 ? denominator : 1;
            frame.picture_aspect_ratio = height > 0 ? (float)width / (float)height : 16.0f / 9.0f;
            frame.frame_format_type = NDIlib_frame_format_type_progressive;
            frame.timecode = timecode;
            frame.p_data = base;
            frame.line_stride_in_bytes = (int)stride;
            frame.p_metadata = NULL;
            frame.timestamp = timecode;

            NDIlib_send_send_video_v2(_sender, &frame);
            CVPixelBufferUnlockBaseAddress(pixelBuffer, kCVPixelBufferLock_ReadOnly);
            return;
        }

        // The capture pipeline normally emits 8-bit bi-planar YUV. Convert to
        // BGRA for NDI with a cached Core Image context (GPU-backed when
        // possible). This path is capability-gated by the optional SDK build.
        dispatch_once(&PSNDIContextOnce, ^{
            PSNDIContext = [CIContext contextWithOptions:@{kCIContextUseSoftwareRenderer: @NO}];
        });
        if (PSNDIContext == nil) {
            return;
        }

        const size_t width = CVPixelBufferGetWidth(pixelBuffer);
        const size_t height = CVPixelBufferGetHeight(pixelBuffer);
        NSDictionary *attributes = @{(id)kCVPixelBufferIOSurfacePropertiesKey: @{}};
        CVPixelBufferRef converted = NULL;
        if (CVPixelBufferCreate(kCFAllocatorDefault, width, height, kCVPixelFormatType_32BGRA,
                                (__bridge CFDictionaryRef)attributes, &converted) != kCVReturnSuccess ||
            converted == NULL) {
            return;
        }

        CIImage *image = [CIImage imageWithCVPixelBuffer:pixelBuffer];
        [PSNDIContext render:image toCVPixelBuffer:converted];

        if (CVPixelBufferLockBaseAddress(converted, kCVPixelBufferLock_ReadOnly) == kCVReturnSuccess) {
            NDIlib_video_frame_v2_t frame;
            memset(&frame, 0, sizeof(frame));
            frame.xres = (int)width;
            frame.yres = (int)height;
            frame.FourCC = NDIlib_FourCC_video_type_BGRA;
            frame.frame_rate_N = numerator > 0 ? numerator : 30;
            frame.frame_rate_D = denominator > 0 ? denominator : 1;
            frame.picture_aspect_ratio = height > 0 ? (float)width / (float)height : 16.0f / 9.0f;
            frame.frame_format_type = NDIlib_frame_format_type_progressive;
            frame.timecode = timecode;
            frame.p_data = (uint8_t *)CVPixelBufferGetBaseAddress(converted);
            frame.line_stride_in_bytes = (int)CVPixelBufferGetBytesPerRow(converted);
            frame.timestamp = timecode;
            NDIlib_send_send_video_v2(_sender, &frame);
            CVPixelBufferUnlockBaseAddress(converted, kCVPixelBufferLock_ReadOnly);
        }

        CVPixelBufferRelease(converted);
    }
#else
    (void)timecode;
    (void)numerator;
    (void)denominator;
#endif
}

- (void)sendAudioSampleBuffer:(CMSampleBufferRef)sampleBuffer {
    if (sampleBuffer == NULL) {
        return;
    }

#if defined(NDI_SDK_ENABLED) && NDI_SDK_ENABLED
    @synchronized (self) {
        if (!_running || _sender == NULL) {
            return;
        }

        CMFormatDescriptionRef format = CMSampleBufferGetFormatDescription(sampleBuffer);
        if (format == NULL) {
            return;
        }
        const AudioStreamBasicDescription *asbd = CMAudioFormatDescriptionGetStreamBasicDescription(format);
        if (asbd == NULL || asbd->mFormatID != kAudioFormatLinearPCM || !(asbd->mFormatFlags & kAudioFormatFlagIsFloat)) {
            return;
        }

        CMBlockBufferRef blockBuffer = NULL;
        AudioBufferList audioBufferList;
        OSStatus status = CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            NULL,
            &audioBufferList,
            sizeof(audioBufferList),
            NULL,
            NULL,
            kCMSampleBufferFlag_AudioBufferList_Assure16ByteAlignment,
            &blockBuffer
        );
        if (status != noErr || audioBufferList.mNumberBuffers == 0) {
            if (blockBuffer) {
                CFRelease(blockBuffer);
            }
            return;
        }

        const AudioBuffer *buffer = &audioBufferList.mBuffers[0];
        const int channels = (int)asbd->mChannelsPerFrame;
        const int samples = (int)CMSampleBufferGetNumSamples(sampleBuffer);

        NDIlib_audio_frame_v2_t frame;
        memset(&frame, 0, sizeof(frame));
        frame.sample_rate = (int)asbd->mSampleRate;
        frame.no_channels = channels;
        frame.no_samples = samples;
        const CMTime pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer);
        frame.timecode = (int64_t)(CMTimeGetSeconds(pts) * 10000000.0);
        frame.p_data = (float *)buffer->mData;
        // Interleaved float32. The capture output is configured mono; any
        // multi-channel float buffer remains interleaved with stride 0.
        frame.channel_stride_in_bytes = 0;
        frame.p_metadata = NULL;
        frame.timestamp = frame.timecode;

        NDIlib_send_send_audio_v2(_sender, &frame);

        if (blockBuffer) {
            CFRelease(blockBuffer);
        }
    }
#else
    (void)sampleBuffer;
#endif
}

@end
