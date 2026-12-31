#include <jni.h>
#include <android/bitmap.h>
#include <arm_neon.h>

// FB02 slot 0 is packed RGB888. Convert into the same mutable bitmap on every frame.
JNIEXPORT jboolean JNICALL Java_com_tinydroid_alas_FrameView_unpack(
        JNIEnv *env, jclass cls, jobject source, jobject bitmap) {
    (void)cls;
    const uint8_t *rgb = (*env)->GetDirectBufferAddress(env, source);
    AndroidBitmapInfo info;
    void *dst;
    if (!rgb || (*env)->GetDirectBufferCapacity(env, source) < 1280 * 720 * 3 ||
        AndroidBitmap_getInfo(env, bitmap, &info) != 0 ||
        info.width != 1280 || info.height != 720 || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        AndroidBitmap_lockPixels(env, bitmap, &dst) != 0) return JNI_FALSE;
    const uint8x16_t alpha = vdupq_n_u8(255);
    for (unsigned y = 0; y < info.height; ++y) {
        uint8_t *row = (uint8_t *)dst + y * info.stride;
        for (unsigned x = 0; x < info.width; x += 16, rgb += 48) {
            uint8x16x3_t c = vld3q_u8(rgb);
            uint8x16x4_t rgba = {{c.val[0], c.val[1], c.val[2], alpha}};
            vst4q_u8(row + 4 * x, rgba);
        }
    }
    return AndroidBitmap_unlockPixels(env, bitmap) == 0;
}
