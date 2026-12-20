// JNI bridge for the DeepFilterNet rate bridge (streamy_denoise.c).
// Resamples in place on the capture buffer and invokes Kotlin's onFrame48(channel) with a
// shared direct ByteBuffer of 480 mono 16-bit PCM samples (960 bytes) for DeepFilterNet.
#include <jni.h>
#include <string.h>
#include "streamy_denoise.h"

namespace {
constexpr jlong kDfFrameSamples = 480;
constexpr size_t kDfFrameBytes = static_cast<size_t>(kDfFrameSamples) * sizeof(short);

struct CallbackCtx {
    JNIEnv* env;
    jobject self;
    jmethodID onFrame48;
    short* directBuf;
};

int jni_frame_cb(void* vctx, int channel, short* frame480) {
    auto* ctx = static_cast<CallbackCtx*>(vctx);
    memcpy(ctx->directBuf, frame480, kDfFrameBytes);
    jint rc = ctx->env->CallIntMethod(ctx->self, ctx->onFrame48, static_cast<jint>(channel));
    if (ctx->env->ExceptionCheck() || rc != 0) return -1;
    memcpy(frame480, ctx->directBuf, kDfFrameBytes);
    return 0;
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_streamy_app_audio_DeepFilterDenoiser_nativeCreate(
        JNIEnv* /*env*/, jobject /*this*/, jint sampleRate, jint channels, jint frameSamples) {
    return reinterpret_cast<jlong>(streamy_denoise_create(sampleRate, channels, frameSamples));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_streamy_app_audio_DeepFilterDenoiser_nativeProcess(
        JNIEnv* env, jobject thiz, jlong ptr, jshortArray pcm, jint n, jobject frameBuf) {
    StreamyDenoise* d = reinterpret_cast<StreamyDenoise*>(ptr);
    if (!d || !pcm || n < 0 || !frameBuf) return -1;
    short* directBuf = static_cast<short*>(env->GetDirectBufferAddress(frameBuf));
    if (!directBuf || env->GetDirectBufferCapacity(frameBuf) != static_cast<jlong>(kDfFrameBytes)) {
        return -1;
    }
    jclass cls = env->GetObjectClass(thiz);
    if (!cls) return -1;
    jmethodID mid = env->GetMethodID(cls, "onFrame48", "(I)I");
    if (!mid) return -1;

    // Mode 0: copy back and release. ART hands out the array's own memory unless it is
    // moved by a concurrent GC, so this is normally zero-copy in both directions.
    jshort* p = env->GetShortArrayElements(pcm, nullptr);
    if (!p) return -1;
    CallbackCtx ctx{env, thiz, mid, directBuf};
    int rc = streamy_denoise_process(d, p, n, jni_frame_cb, &ctx);
    env->ReleaseShortArrayElements(pcm, p, 0);
    return rc;
}

extern "C" JNIEXPORT void JNICALL
Java_com_streamy_app_audio_DeepFilterDenoiser_nativeReset(
        JNIEnv* /*env*/, jobject /*this*/, jlong ptr) {
    streamy_denoise_reset(reinterpret_cast<StreamyDenoise*>(ptr));
}

extern "C" JNIEXPORT void JNICALL
Java_com_streamy_app_audio_DeepFilterDenoiser_nativeDestroy(
        JNIEnv* /*env*/, jobject /*this*/, jlong ptr) {
    streamy_denoise_destroy(reinterpret_cast<StreamyDenoise*>(ptr));
}
