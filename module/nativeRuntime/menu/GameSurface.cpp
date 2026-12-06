#include "version/GameVersion.h"
#include "MenuScreens.h"
#include "MenuInput.h"
#include <EGL/egl.h>
#include <android/log.h>
#include <android/keycodes.h>
#include <dobby.h>
#include <jni.h>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>

namespace {
std::mutex uiLock;
bool installed = false;
bool inputInstalled = false;
uintptr_t gameBase = 0;
std::atomic<bool> enabled{false};
EGLContext lastContext = EGL_NO_CONTEXT;
int frameWidth = 0, frameHeight = 0;
int inputWidth = 0, inputHeight = 0;
std::atomic<bool> hasEditor{false};
JavaVM* vm = nullptr;
jclass controller = nullptr;
jmethodID onEvent = nullptr;
jmethodID editorKey = nullptr;

std::string utf8(JNIEnv* env, jbyteArray bytes) {
    if (!bytes)
        return {};
    const auto size = env->GetArrayLength(bytes);
    std::string result(size, '\0');
    if (size)
        env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte*>(result.data()));
    return result;
}

jbyteArray bytes(JNIEnv* env, const std::string& text) {
    jbyteArray data = env->NewByteArray(static_cast<jsize>(text.size()));
    if (data && !text.empty())
        env->SetByteArrayRegion(data, 0, text.size(), reinterpret_cast<const jbyte*>(text.data()));
    return data;
}

template <typename Callback> void withEnv(Callback call) {
    JNIEnv* env = nullptr;
    bool attach = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED;
    if (attach && vm->AttachCurrentThread(&env, nullptr) != JNI_OK)
        return;
    if (env && env->PushLocalFrame(4) == JNI_OK) {
        call(env);
        if (env->ExceptionCheck()) {
            env->ExceptionDescribe();
            env->ExceptionClear();
        }
        env->PopLocalFrame(nullptr);
    }
    if (attach)
        vm->DetachCurrentThread();
}
void dispatch(const std::string& op, const std::string& id, const std::string& value) {
    withEnv([&](JNIEnv* env) {
        auto operation = bytes(env, op), key = bytes(env, id), argument = bytes(env, value);
        if (!env->ExceptionCheck())
            env->CallStaticVoidMethod(controller, onEvent, operation, key, argument);
    });
}

bool gamePointer(int action, float x, float y) {
    if (!enabled.load(std::memory_order_acquire))
        return false;
    std::lock_guard<std::mutex> lock(uiLock);
    if (frameWidth <= 0 || frameHeight <= 0)
        return false;
    if (inputWidth > 0 && inputHeight > 0) {
        x = x * frameWidth / inputWidth;
        y = y * frameHeight / inputHeight;
    }
    return ysmui::menuScreens.touch(action, x, y, frameWidth, frameHeight);
}
bool gameKey(int action, int code, int meta, int device, int repeat) {
    if (!enabled.load(std::memory_order_acquire))
        return false;
    switch (code) {
    case AKEYCODE_VOLUME_UP:
    case AKEYCODE_VOLUME_DOWN:
    case AKEYCODE_VOLUME_MUTE:
    case AKEYCODE_HOME:
    case AKEYCODE_APP_SWITCH:
    case AKEYCODE_POWER:
        return false;
    }
    if (hasEditor.load(std::memory_order_acquire)) {
        withEnv([&](JNIEnv* env) {
            env->CallStaticVoidMethod(controller, editorKey, action, code, meta, device, repeat);
        });
        return true;
    }
    std::lock_guard<std::mutex> lock(uiLock);
    if (!ysmui::menuScreens.visible())
        return false;
    if (action == 0 && repeat == 0 && (code == AKEYCODE_BACK || code == AKEYCODE_ESCAPE))
        ysmui::menuScreens.back();
    return true;
}

EGLBoolean present(EGLDisplay display, EGLSurface surface) {
    static std::atomic_flag reported = ATOMIC_FLAG_INIT;
    if (!reported.test_and_set())
        __android_log_print(
            ANDROID_LOG_INFO, "YsmNativeUI", "First game swap: foreground=%d draw=%p surface=%p context=%p",
            int(enabled.load()), eglGetCurrentSurface(EGL_DRAW), surface, eglGetCurrentContext());
    if (enabled.load(std::memory_order_acquire) && eglGetCurrentSurface(EGL_DRAW) == surface) {
        EGLContext context = eglGetCurrentContext();
        if (context != EGL_NO_CONTEXT) {
            std::lock_guard<std::mutex> lock(uiLock);
            if (!inputInstalled) {
                inputInstalled = installMenuInput(gameBase, gamePointer, gameKey);
                if (!inputInstalled)
                    return eglSwapBuffers(display, surface);
            }
            if (context != lastContext) {
                ysmui::menuScreens.contextLost();
                lastContext = context;
            }
            EGLint w = 0, h = 0;
            if (eglQuerySurface(display, surface, EGL_WIDTH, &w) &&
                eglQuerySurface(display, surface, EGL_HEIGHT, &h) && w > 0 && h > 0) {
                if (frameWidth != w || frameHeight != h)
                    __android_log_print(ANDROID_LOG_INFO, "YsmNativeUI", "Game presentation surface %dx%d", w,
                                        h);
                frameWidth = w;
                frameHeight = h;
                ysmui::menuScreens.draw(w, h);
            }
        }
    }
    // 菜单插入游戏自己的交换入口，绘制完成后由 EGL 提交原来的表面。
    return eglSwapBuffers(display, surface);
}

bool installPresentation() {
    if (installed)
        return true;
    const auto base = gameImageBase();
    if (!base)
        return false;
    gameBase = base;
    // 接入游戏的 EGL 导入入口之前比对当前版本记录的指令字节。
    void* entry = reinterpret_cast<void*>(base + gameVersion.swapBuffersImport);
    if (std::memcmp(entry, gameVersion.swapBuffersBytes.data(), gameVersion.swapBuffersBytes.size()) != 0)
        return false;
    dobby_dummy_func_t original{};
    installed = DobbyHook(entry, reinterpret_cast<dobby_dummy_func_t>(present), &original) == 0;
    return installed;
}
} // namespace

extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_GameMenu_connect(JNIEnv* env, jclass cls,
                                                                                 jbyteArray directory) {
    std::lock_guard<std::mutex> lock(uiLock);
    if (!controller) {
        onEvent = env->GetStaticMethodID(cls, "onEvent", "([B[B[B)V");
        editorKey = env->GetStaticMethodID(cls, "onEditorKey", "(IIIII)V");
        if (!onEvent || !editorKey || env->GetJavaVM(&vm) != JNI_OK)
            return false;
        controller = static_cast<jclass>(env->NewGlobalRef(cls));
        if (!controller)
            return false;
    }
    if (!installPresentation()) {
        __android_log_print(ANDROID_LOG_ERROR, "YsmNativeUI", "Game presentation entry unavailable");
        return false;
    }
    inputInstalled = installMenuInput(gameBase, gamePointer, gameKey);
    __android_log_print(ANDROID_LOG_INFO, "YsmNativeUI", "Connected game presentation");
    ysmui::menuScreens.configure(utf8(env, directory), dispatch);
    ysmui::menuScreens.setEnabled(true);
    enabled.store(true, std::memory_order_release);
    return true;
}

extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_GameMenu_foreground(JNIEnv*, jclass,
                                                                                jboolean active) {
    std::lock_guard<std::mutex> lock(uiLock);
    ysmui::menuScreens.setEnabled(active);
    enabled.store(active && installed, std::memory_order_release);
    __android_log_print(ANDROID_LOG_INFO, "YsmNativeUI", "Game foreground=%d", int(active));
}
extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_GameMenu_pointer(JNIEnv*, jclass, jint action,
                                                                                 jfloat x, jfloat y, jint w,
                                                                                 jint h) {
    if (!enabled.load() || w <= 0 || h <= 0)
        return false;
    std::lock_guard<std::mutex> lock(uiLock);
    return frameWidth > 0 && frameHeight > 0 &&
           ysmui::menuScreens.touch(action, x * frameWidth / w, y * frameHeight / h, frameWidth, frameHeight);
}
extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_GameMenu_back(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(uiLock);
    return enabled.load() && ysmui::menuScreens.back();
}
extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_GameMenu_state(JNIEnv* env, jclass,
                                                                           jbyteArray json) {
    std::lock_guard<std::mutex> lock(uiLock);
    ysmui::menuScreens.snapshot(utf8(env, json));
}
extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_GameMenu_page(JNIEnv* env, jclass,
                                                                          jbyteArray name) {
    std::lock_guard<std::mutex> lock(uiLock);
    ysmui::menuScreens.show(utf8(env, name));
}
extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_GameMenu_text(JNIEnv* env, jclass,
                                                                          jbyteArray value) {
    std::lock_guard<std::mutex> lock(uiLock);
    ysmui::menuScreens.setText(utf8(env, value));
}
extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_GameMenu_editing(JNIEnv*, jclass,
                                                                             jboolean value) {
    hasEditor.store(value, std::memory_order_release);
}
extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_GameMenu_extent(JNIEnv*, jclass, jint w, jint h) {
    std::lock_guard<std::mutex> lock(uiLock);
    inputWidth = w;
    inputHeight = h;
}
