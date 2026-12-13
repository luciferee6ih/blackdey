#include <android/log.h>
#include <jni.h>

#include <cstdint>
#include <mutex>
#include <string>

extern "C" {
int direct_start(const char* config);
int direct_stop();
int direct_is_running();
int direct_is_ready();
const char* direct_last_error();
const char* direct_last_log();
void direct_set_socket_protector(int (*protector)(int));
}

namespace {
constexpr const char* kTag = "Blackdey-DIRECT";

JavaVM* vm = nullptr;
jobject vpn_service = nullptr;
jmethodID protect_method = nullptr;
// Guards the two fields above only; never held across the call into Java, so one slow
// VpnService.protect cannot stall every other socket the core opens at the same moment.
std::mutex vpn_mutex;

// Core threads attach once and detach on thread exit (a thread exiting attached aborts ART).
struct ThreadAttachment {
    bool attached = false;
    ~ThreadAttachment() {
        if (attached && vm != nullptr) vm->DetachCurrentThread();
    }
};
thread_local ThreadAttachment t_attachment;

JNIEnv* current_env() {
    if (vm == nullptr) return nullptr;
    JNIEnv* env = nullptr;
    const jint state = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (state == JNI_OK) return env;
    if (state != JNI_EDETACHED) return nullptr;
    if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "[DIRECT] native thread could not attach to the VM");
        return nullptr;
    }
    t_attachment.attached = true;
    return env;
}

// JNI's GetStringUTFChars/NewStringUTF speak "modified UTF-8" (surrogate pairs as two 3-byte
// sequences, NUL as two bytes); the Rust core speaks real UTF-8. Convert through UTF-16 so a
// non-BMP character in a config (custom domain, profile name) or a log line can neither break
// the core's JSON parser nor trip CheckJNI.
std::string copy_jstring(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const jsize length = env->GetStringLength(value);
    const jchar* chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string out;
    out.reserve(static_cast<size_t>(length) + 8);
    for (jsize i = 0; i < length; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < length && chars[i + 1] >= 0xDC00 && chars[i + 1] <= 0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) << 10) + (chars[i + 1] - 0xDC00);
            ++i;
        } else if (cp >= 0xD800 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }
        if (cp < 0x80) {
            out.push_back(static_cast<char>(cp));
        } else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    env->ReleaseStringChars(value, chars);
    return out;
}

jstring new_jstring(JNIEnv* env, const char* utf8) {
    if (utf8 == nullptr) utf8 = "";
    std::u16string units;
    const auto* p = reinterpret_cast<const unsigned char*>(utf8);
    while (*p != 0) {
        uint32_t cp;
        int extra;
        if (*p < 0x80) { cp = *p; extra = 0; }
        else if ((*p & 0xE0) == 0xC0) { cp = *p & 0x1F; extra = 1; }
        else if ((*p & 0xF0) == 0xE0) { cp = *p & 0x0F; extra = 2; }
        else if ((*p & 0xF8) == 0xF0) { cp = *p & 0x07; extra = 3; }
        else { units.push_back(0xFFFD); ++p; continue; }
        ++p;
        bool valid = true;
        for (int k = 0; k < extra; ++k) {
            if ((*p & 0xC0) != 0x80) { valid = false; break; }
            cp = (cp << 6) | (*p & 0x3F);
            ++p;
        }
        if (!valid || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) { units.push_back(0xFFFD); continue; }
        if (cp >= 0x10000) {
            cp -= 0x10000;
            units.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            units.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        } else {
            units.push_back(static_cast<char16_t>(cp));
        }
    }
    return env->NewString(reinterpret_cast<const jchar*>(units.data()), static_cast<jsize>(units.size()));
}

int protect_socket(int fd) {
    JNIEnv* env = current_env();
    if (env == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "[DIRECT] protect fd=%d failed: no JNI env", fd);
        return 0;
    }
    jobject service = nullptr;
    jmethodID method = nullptr;
    {
        std::lock_guard<std::mutex> lock(vpn_mutex);
        if (vpn_service != nullptr && protect_method != nullptr) {
            service = env->NewLocalRef(vpn_service);
            method = protect_method;
        }
    }
    if (service == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "[DIRECT] protect fd=%d skipped: VPN service detached", fd);
        return 0;
    }
    const jboolean allowed = env->CallBooleanMethod(service, method, fd);
    env->DeleteLocalRef(service);
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        __android_log_print(ANDROID_LOG_ERROR, kTag, "[DIRECT] protect fd=%d threw in VpnService.protect", fd);
        return 0;
    }
    if (!allowed) __android_log_print(ANDROID_LOG_WARN, kTag, "[DIRECT] protect fd=%d refused by VpnService", fd);
    return allowed ? 1 : 0;
}

void throw_state(JNIEnv* env, const char* message) {
    if (env->ExceptionCheck()) env->ExceptionClear();
    const jclass error = env->FindClass("java/lang/IllegalStateException");
    if (error != nullptr) {
        env->ThrowNew(error, message);
        env->DeleteLocalRef(error);
    }
}
}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* java_vm, void*) {
    vm = java_vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT void JNICALL
Java_com_uacspoofer_mobile_engine_direct_DirectNative_nativeAttach(JNIEnv* env, jclass, jobject service) {
    if (service == nullptr) {
        throw_state(env, "DIRECT attach: no VPN service");
        return;
    }
    const jclass service_class = env->GetObjectClass(service);
    if (service_class == nullptr) {
        throw_state(env, "DIRECT attach: VPN service class not readable");
        return;
    }
    const jmethodID method = env->GetMethodID(service_class, "protectSocket", "(I)Z");
    env->DeleteLocalRef(service_class);
    if (method == nullptr) {
        // Renamed or removed by the release shrinker: fail this connect with a readable reason.
        __android_log_print(ANDROID_LOG_ERROR, kTag, "[DIRECT] attach: protectSocket=MISSING");
        throw_state(env, "DIRECT attach: VPN socket protect callback is missing in this build");
        return;
    }

    const jobject service_ref = env->NewGlobalRef(service);
    if (service_ref == nullptr) {
        throw_state(env, "DIRECT attach: out of JNI references");
        return;
    }
    {
        std::lock_guard<std::mutex> lock(vpn_mutex);
        if (vpn_service != nullptr) env->DeleteGlobalRef(vpn_service);
        vpn_service = service_ref;
        protect_method = method;
    }
    direct_set_socket_protector(protect_socket);
}

extern "C" JNIEXPORT void JNICALL
Java_com_uacspoofer_mobile_engine_direct_DirectNative_nativeDetach(JNIEnv* env, jclass) {
    direct_set_socket_protector(nullptr);
    std::lock_guard<std::mutex> lock(vpn_mutex);
    if (vpn_service != nullptr) env->DeleteGlobalRef(vpn_service);
    vpn_service = nullptr;
    protect_method = nullptr;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_direct_DirectNative_nativeStart(JNIEnv* env, jclass, jstring config) {
    const std::string text = copy_jstring(env, config);
    if (text.empty()) return -1;
    return direct_start(text.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_direct_DirectNative_nativeStop(JNIEnv*, jclass) {
    return direct_stop();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_uacspoofer_mobile_engine_direct_DirectNative_nativeIsRunning(JNIEnv*, jclass) {
    return direct_is_running() != 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_uacspoofer_mobile_engine_direct_DirectNative_nativeIsReady(JNIEnv*, jclass) {
    return direct_is_ready() != 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_uacspoofer_mobile_engine_direct_DirectNative_nativeLastError(JNIEnv* env, jclass) {
    return new_jstring(env, direct_last_error());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_uacspoofer_mobile_engine_direct_DirectNative_nativeLastLog(JNIEnv* env, jclass) {
    return new_jstring(env, direct_last_log());
}
