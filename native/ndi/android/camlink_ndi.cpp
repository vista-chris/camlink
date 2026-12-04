#include <jni.h>

#include <Processing.NDI.Lib.h>

#include <android/log.h>

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "CamLinkNDI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct SenderHandle {
    NDIlib_send_instance_t sender = nullptr;
    std::string name;
    std::mutex mutex;
    std::vector<uint8_t> uyvy;
    std::vector<int16_t> planarAudio;
};

SenderHandle* fromJlong(jlong handle) {
    return reinterpret_cast<SenderHandle*>(handle);
}

std::string toStdString(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

bool i420ToUyvy(
    const uint8_t* i420,
    int width,
    int height,
    std::vector<uint8_t>& output) {
    if (i420 == nullptr || width <= 0 || height <= 0) return false;
    if ((width % 2) != 0 || (height % 2) != 0) {
        // NDI UYVY requires even dimensions. The Kotlin side also rejects odd
        // frames, but defend here as this is a JNI boundary.
        return false;
    }

    const int chromaWidth = (width + 1) / 2;
    const int chromaHeight = (height + 1) / 2;
    const size_t ySize = static_cast<size_t>(width) * height;
    const size_t chromaSize = static_cast<size_t>(chromaWidth) * chromaHeight;
    const uint8_t* yPlane = i420;
    const uint8_t* uPlane = yPlane + ySize;
    const uint8_t* vPlane = uPlane + chromaSize;

    const size_t required = static_cast<size_t>(width) * height * 2;
    if (output.size() < required) output.resize(required);

    for (int row = 0; row < height; ++row) {
        uint8_t* destination = output.data() + static_cast<size_t>(row) * width * 2;
        const uint8_t* yRow = yPlane + static_cast<size_t>(row) * width;
        const uint8_t* uRow = uPlane + static_cast<size_t>(row / 2) * chromaWidth;
        const uint8_t* vRow = vPlane + static_cast<size_t>(row / 2) * chromaWidth;

        for (int x = 0; x < width; x += 2) {
            const int chromaIndex = x / 2;
            const int nextX = (x + 1 < width) ? x + 1 : x;
            destination[0] = uRow[chromaIndex];
            destination[1] = yRow[x];
            destination[2] = vRow[chromaIndex];
            destination[3] = yRow[nextX];
            destination += 4;
        }
    }
    return true;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_studio_camlink_ndi_NdiSender_nativeCreate(JNIEnv* env, jobject /*thiz*/, jstring jName) {
    const std::string name = toStdString(env, jName);
    if (name.empty()) {
        LOGE("NDI source name is empty");
        return 0;
    }
    if (!NDIlib_initialize()) {
        LOGE("NDIlib_initialize failed (CPU/OS unsupported?)");
        return 0;
    }

    auto handle = std::make_unique<SenderHandle>();
    handle->name = name;

    NDIlib_send_create_t description{};
    description.p_ndi_name = handle->name.c_str();
    description.p_groups = nullptr;
    description.clock_video = true;
    description.clock_audio = true;

    handle->sender = NDIlib_send_create(&description);
    if (handle->sender == nullptr) {
        LOGE("NDIlib_send_create failed for '%s'", name.c_str());
        return 0;
    }

    LOGI("NDI sender created: %s", name.c_str());
    return reinterpret_cast<jlong>(handle.release());
}

JNIEXPORT jboolean JNICALL
Java_studio_camlink_ndi_NdiSender_nativeSendVideo(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong jHandle,
    jobject jBuffer,
    jint width,
    jint height,
    jint fpsNumerator,
    jint fpsDenominator) {
    SenderHandle* handle = fromJlong(jHandle);
    if (handle == nullptr || handle->sender == nullptr) return JNI_FALSE;
    if (jBuffer == nullptr) return JNI_FALSE;

    auto* data = static_cast<uint8_t*>(env->GetDirectBufferAddress(jBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(jBuffer);
    if (data == nullptr || capacity < 0) return JNI_FALSE;
    const size_t required = static_cast<size_t>(width) * height * 3 / 2;
    if (static_cast<size_t>(capacity) < required) return JNI_FALSE;
    if (fpsNumerator <= 0 || fpsDenominator <= 0) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(handle->mutex);
    if (!i420ToUyvy(data, width, height, handle->uyvy)) {
        return JNI_FALSE;
    }

    NDIlib_video_frame_v2_t frame{};
    frame.xres = width;
    frame.yres = height;
    frame.FourCC = NDIlib_FourCC_video_type_UYVY;
    frame.frame_rate_N = fpsNumerator;
    frame.frame_rate_D = fpsDenominator;
    frame.picture_aspect_ratio = static_cast<float>(width) / static_cast<float>(height);
    frame.frame_format_type = NDIlib_frame_format_type_progressive;
    frame.timecode = NDIlib_send_timecode_synthesize;
    frame.p_data = handle->uyvy.data();
    frame.line_stride_in_bytes = width * 2;
    frame.p_metadata = nullptr;
    frame.timestamp = 0;

    NDIlib_send_send_video_v2(handle->sender, &frame);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_studio_camlink_ndi_NdiSender_nativeSendAudio(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong jHandle,
    jshortArray jSamples,
    jint sampleRate,
    jint channels) {
    SenderHandle* handle = fromJlong(jHandle);
    if (handle == nullptr || handle->sender == nullptr) return JNI_FALSE;
    if (jSamples == nullptr || sampleRate <= 0 || channels <= 0) return JNI_FALSE;

    const jsize length = env->GetArrayLength(jSamples);
    if (length <= 0 || (length % channels) != 0) return JNI_FALSE;
    const int noSamples = length / channels;

    std::vector<int16_t> interleaved(static_cast<size_t>(length));
    env->GetShortArrayRegion(jSamples, 0, length, interleaved.data());

    std::lock_guard<std::mutex> lock(handle->mutex);
    handle->planarAudio.resize(static_cast<size_t>(length));
    for (int channel = 0; channel < channels; ++channel) {
        int16_t* destination = handle->planarAudio.data() +
            static_cast<size_t>(channel) * noSamples;
        for (int sample = 0; sample < noSamples; ++sample) {
            destination[sample] = interleaved[static_cast<size_t>(sample) * channels + channel];
        }
    }

    NDIlib_audio_frame_v2_t frame{};
    frame.sample_rate = sampleRate;
    frame.no_channels = channels;
    frame.no_samples = noSamples;
    frame.timecode = NDIlib_send_timecode_synthesize;
    frame.p_data = handle->planarAudio.data();
    frame.channel_stride_in_bytes = noSamples * static_cast<int>(sizeof(int16_t));
    frame.p_metadata = nullptr;
    frame.timestamp = 0;

    NDIlib_send_send_audio_v2(handle->sender, &frame);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_studio_camlink_ndi_NdiSender_nativeDestroy(JNIEnv* /*env*/, jobject /*thiz*/, jlong jHandle) {
    SenderHandle* handle = fromJlong(jHandle);
    if (handle == nullptr) return;
    {
        std::lock_guard<std::mutex> lock(handle->mutex);
        if (handle->sender != nullptr) {
            NDIlib_send_destroy(handle->sender);
            handle->sender = nullptr;
        }
    }
    LOGI("NDI sender destroyed");
    delete handle;
}

}  // extern "C"
