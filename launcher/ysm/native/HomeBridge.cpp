#include "home/HomeScreen.h"
#include <android/asset_manager_jni.h>
#include <android/native_window_jni.h>
#include <android/log.h>
#include <jni.h>
#include <memory>

using launcher::HomeScreen;

// 返回的句柄归 Activity 持有；初始化失败时 unique_ptr 会释放已取得的窗口与 EGL 资源。
extern "C" JNIEXPORT jlong JNICALL Java_org_ysm_launcher_LauncherActivity_attach(JNIEnv *env, jclass,
                                                                                 jobject surface,
                                                                                 jobject assets,
                                                                                 jstring gameVersion) {
    const jchar *chars = env->GetStringChars(gameVersion, nullptr);
    if (!chars)
        return 0;
    std::u32string version(chars, chars + env->GetStringLength(gameVersion));
    env->ReleaseStringChars(gameVersion, chars);
    auto screen = std::make_unique<HomeScreen>(ANativeWindow_fromSurface(env, surface), std::move(version));
    if (!screen->open(AAssetManager_fromJava(env, assets))) {
        __android_log_print(ANDROID_LOG_ERROR, "YsmLauncher", "Unable to create EGL home, error %x",
                            eglGetError());
        return 0;
    }
    return reinterpret_cast<jlong>(screen.release());
}
extern "C" JNIEXPORT void JNICALL Java_org_ysm_launcher_LauncherActivity_detach(JNIEnv *, jclass, jlong ptr) {
    delete reinterpret_cast<HomeScreen *>(ptr);
}
extern "C" JNIEXPORT void JNICALL Java_org_ysm_launcher_LauncherActivity_draw(JNIEnv *, jclass, jlong ptr,
                                                                              jboolean on, jint status,
                                                                              jint pressed, jint focus) {
    reinterpret_cast<HomeScreen *>(ptr)->drawFrame(on, status, pressed, focus);
}
extern "C" JNIEXPORT jint JNICALL Java_org_ysm_launcher_LauncherActivity_hit(JNIEnv *, jclass, jlong ptr,
                                                                             jfloat x, jfloat y) {
    return reinterpret_cast<HomeScreen *>(ptr)->hitControl(x, y);
}
