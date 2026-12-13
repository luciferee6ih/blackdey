#include <android/log.h>
#include <jni.h>

#include <cstdint>
#include <mutex>
#include <string>

extern "C" {
int aether_prepare_json(const char* json);
int aether_zt_request_email_code(const char* team, const char* email);
int aether_zt_confirm_email_code(const char* code);
const char* aether_last_result();
int aether_start_json_with_tun(const char* json, int tun_fd);
int aether_start_json(const char* json);
int aether_stop();
int aether_cancel_prepare();
int aether_is_running();
int aether_is_ready();
const char* aether_last_error();
const char* aether_last_log();
void aether_set_socket_protector(int (*protector)(int));
void aether_set_event_callback(void (*callback)(const char*));
}

namespace {
constexpr const char* kTag = "Blackdey-WARP";

JavaVM* g_vm = nullptr;
jobject g_service = nullptr;
jmethodID g_protect_socket = nullptr;
jmethodID g_on_event = nullptr;
// Guards only the four fields above. It is never held across a call into Java: the event
// callback goes into app code (logging, status stores) and must not stall socket protection
// on other native threads or deadlock against attach/detach.
std::mutex g_service_mutex;

// Native threads of the core (tokio workers) are attached to the VM once and detached when the
// thread exits, instead of attach/detach on every callback (one per outbound socket and one per
// log line or traffic tick). A thread that exits while still attached aborts ART, so the detach
// lives in a thread_local destructor that runs on every thread exit.
struct ThreadAttachment {
    bool attached = false;
    ~ThreadAttachment() {
        if (attached && g_vm != nullptr) g_vm->DetachCurrentThread();
    }
};
thread_local ThreadAttachment t_attachment;

JNIEnv* current_env() {
    if (g_vm == nullptr) return nullptr;
    JNIEnv* env = nullptr;
    const jint state = g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (state == JNI_OK) return env;
    if (state != JNI_EDETACHED) return nullptr;
    if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "[WARP] native thread could not attach to the VM");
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

// Takes a local reference to the current service under the lock, so the Java call itself runs
// unlocked and a concurrent detach cannot free the object mid-call.
jobject service_ref(JNIEnv* env, jmethodID* method, bool event) {
    std::lock_guard<std::mutex> lock(g_service_mutex);
    const jmethodID wanted = event ? g_on_event : g_protect_socket;
    if (g_service == nullptr || wanted == nullptr) return nullptr;
    *method = wanted;
    return env->NewLocalRef(g_service);
}

void on_event(const char* json) {
    JNIEnv* env = current_env();
    if (env == nullptr) return;
    jmethodID method = nullptr;
    const jobject service = service_ref(env, &method, true);
    if (service == nullptr) return;
    const jstring jjson = new_jstring(env, json);
    if (jjson != nullptr) {
        env->CallVoidMethod(service, method, jjson);
        env->DeleteLocalRef(jjson);
    }
    if (env->ExceptionCheck()) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "[WARP] event callback threw; event dropped");
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
    env->DeleteLocalRef(service);
}

int protect_socket(int fd) {
    JNIEnv* env = current_env();
    if (env == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "[WARP] protect fd=%d failed: no JNI env", fd);
        return 0;
    }
    jmethodID method = nullptr;
    const jobject service = service_ref(env, &method, false);
    if (service == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "[WARP] protect fd=%d skipped: VPN service detached", fd);
        return 0;
    }
    const jboolean ok = env->CallBooleanMethod(service, method, fd);
    env->DeleteLocalRef(service);
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        __android_log_print(ANDROID_LOG_ERROR, kTag, "[WARP] protect fd=%d threw in VpnService.protect", fd);
        return 0;
    }
    if (!ok) __android_log_print(ANDROID_LOG_WARN, kTag, "[WARP] protect fd=%d refused by VpnService", fd);
    return ok ? 1 : 0;
}

void throw_state(JNIEnv* env, const char* message) {
    if (env->ExceptionCheck()) env->ExceptionClear();
    const jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type != nullptr) {
        env->ThrowNew(type, message);
        env->DeleteLocalRef(type);
    }
}

jstring last_string(JNIEnv* env, const char* value) {
    return new_jstring(env, value);
}
}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativePrepare(JNIEnv* env, jobject, jstring config) {
    const auto config_text = copy_jstring(env, config);
    if (config_text.empty()) return -1;
    const int code = aether_prepare_json(config_text.c_str());
    return code;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeLastResult(JNIEnv* env, jobject) {
    return last_string(env, aether_last_result());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeRequestEmailCode(
    JNIEnv* env, jobject, jstring team, jstring email) {
    const auto team_text = copy_jstring(env, team);
    const auto email_text = copy_jstring(env, email);
    return aether_zt_request_email_code(team_text.c_str(), email_text.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeConfirmEmailCode(
    JNIEnv* env, jobject, jstring code) {
    const auto code_text = copy_jstring(env, code);
    return aether_zt_confirm_email_code(code_text.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeStart(JNIEnv* env, jobject, jstring config, jint tun_fd) {
    const auto config_text = copy_jstring(env, config);
    if (config_text.empty()) return -1;
    return aether_start_json_with_tun(config_text.c_str(), tun_fd);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeStartProxy(JNIEnv* env, jobject, jstring config) {
    const auto config_text = copy_jstring(env, config);
    if (config_text.empty()) return -1;
    return aether_start_json(config_text.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeStop(JNIEnv*, jobject) {
    return aether_stop();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeCancelPrepare(JNIEnv*, jobject) {
    return aether_cancel_prepare();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeIsRunning(JNIEnv*, jobject) {
    return aether_is_running() != 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeIsReady(JNIEnv*, jobject) {
    return aether_is_ready() != 0;
}


extern "C" JNIEXPORT jstring JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeLastError(JNIEnv* env, jobject) {
    return last_string(env, aether_last_error());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeLastLog(JNIEnv* env, jobject) {
    return last_string(env, aether_last_log());
}

extern "C" JNIEXPORT void JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeAttach(JNIEnv* env, jobject, jobject service) {
    if (service == nullptr) {
        throw_state(env, "WARP attach: no VPN service");
        return;
    }
    // Look both callbacks up before touching the shared state: a missing one (renamed or removed
    // by the release shrinker) must fail this connect with a readable reason, never leave a
    // pending NoSuchMethodError behind further JNI calls.
    const jclass type = env->GetObjectClass(service);
    const jmethodID protect = env->GetMethodID(type, "protectSocket", "(I)Z");
    if (protect == nullptr || env->ExceptionCheck()) env->ExceptionClear();
    const jmethodID event = env->GetMethodID(type, "onEvent", "(Ljava/lang/String;)V");
    if (event == nullptr || env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(type);
    if (protect == nullptr || event == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "Blackdey-WARP", "attach: protectSocket=%s onEvent=%s",
            protect ? "ok" : "MISSING", event ? "ok" : "MISSING");
        throw_state(env, protect == nullptr
            ? "WARP attach: VPN socket protect callback is missing in this build"
            : "WARP attach: event callback is missing in this build");
        return;
    }
    const jobject global = env->NewGlobalRef(service);
    if (global == nullptr) {
        throw_state(env, "WARP attach: out of JNI references");
        return;
    }
    {
        std::lock_guard<std::mutex> lock(g_service_mutex);
        if (g_service != nullptr) env->DeleteGlobalRef(g_service);
        g_service = global;
        g_protect_socket = protect;
        g_on_event = event;
    }
    aether_set_socket_protector(protect_socket);
    aether_set_event_callback(on_event);
}

extern "C" JNIEXPORT void JNICALL
Java_com_uacspoofer_mobile_engine_pow_AetherNative_nativeDetach(JNIEnv* env, jobject) {
    aether_set_event_callback(nullptr);
    aether_set_socket_protector(nullptr);
    std::lock_guard<std::mutex> lock(g_service_mutex);
    if (g_service != nullptr) env->DeleteGlobalRef(g_service);
    g_service = nullptr;
    g_protect_socket = nullptr;
    g_on_event = nullptr;
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}
