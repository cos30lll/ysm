#include <cstdint>
#include <jni.h>
int bodyFormKey(uint64_t);
bool bodyFormValue(uint64_t,int,const void*,const void*);

extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_ModelFormCheck_access(
        JNIEnv*,jclass,jlong key,jlong player,jlong level) {
    int route=bodyFormKey(static_cast<uint64_t>(key));
    return route>=0 && bodyFormValue(static_cast<uint64_t>(key),route,
            reinterpret_cast<const void*>(static_cast<uintptr_t>(player)),
            reinterpret_cast<const void*>(static_cast<uintptr_t>(level)));
}
