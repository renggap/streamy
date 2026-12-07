// JNI bridge for the RNNoise denoiser (streamy_denoise.c). In place on the capture buffer.
#include <jni.h>
#include "streamy_denoise.h"

extern "C" JNIEXPORT jlong JNICALL
Java_com_streamy_app_audio_RnnoiseDenoiser_nativeCreate(
        JNIEnv* /*env*/, jobject /*this*/, jint sampleRate, jint channels, jint frameSamples) {
    return reinterpret_cast<jlong>(streamy_denoise_create(sampleRate, channels, frameSamples, 0));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_streamy_app_audio_RnnoiseDenoiser_nativeProcess(
        JNIEnv* env, jobject /*this*/, jlong ptr, jshortArray pcm, jint n) {
    StreamyDenoise* d = reinterpret_cast<StreamyDenoise*>(ptr);
    if (!d || n < 0) return -1;
    // Mode 0: copy back and release. ART hands out the array's own memory unless it is
    // moved by a concurrent GC, so this is normally zero-copy in both directions.
    jshort* p = env->GetShortArrayElements(pcm, nullptr);
    if (!p) return -1;
    int rc = streamy_denoise_process(d, p, n);
    env->ReleaseShortArrayElements(pcm, p, 0);
    return rc;
}

extern "C" JNIEXPORT void JNICALL
Java_com_streamy_app_audio_RnnoiseDenoiser_nativeDestroy(JNIEnv* /*env*/, jobject /*this*/, jlong ptr) {
    streamy_denoise_destroy(reinterpret_cast<StreamyDenoise*>(ptr));
}
