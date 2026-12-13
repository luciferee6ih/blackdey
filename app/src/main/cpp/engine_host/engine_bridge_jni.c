/* JNI side of the engine host: com.uacspoofer.mobile.engine.host.EngineBridge. */
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "engine_host.h"

#define BRIDGE(name) Java_com_uacspoofer_mobile_engine_host_EngineBridge_##name

JNIEXPORT jint JNICALL BRIDGE(redirectOutput)(JNIEnv* env, jclass clazz, jint out_fd, jint err_fd) {
    (void) env; (void) clazz;
    return eh_redirect_output(out_fd, err_fd);
}

JNIEXPORT jint JNICALL BRIDGE(setEnv)(JNIEnv* env, jclass clazz, jstring key, jstring value) {
    (void) clazz;
    if (key == NULL) return -1;
    const char* k = (*env)->GetStringUTFChars(env, key, NULL);
    const char* v = value ? (*env)->GetStringUTFChars(env, value, NULL) : NULL;
    int rc = eh_setenv(k, v);
    (*env)->ReleaseStringUTFChars(env, key, k);
    if (v) (*env)->ReleaseStringUTFChars(env, value, v);
    return rc;
}

JNIEXPORT jint JNICALL BRIDGE(changeDir)(JNIEnv* env, jclass clazz, jstring path) {
    (void) clazz;
    if (path == NULL) return -1;
    const char* p = (*env)->GetStringUTFChars(env, path, NULL);
    int rc = eh_chdir(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return rc;
}

JNIEXPORT jstring JNICALL BRIDGE(open)(JNIEnv* env, jclass clazz, jstring path) {
    (void) clazz;
    if (path == NULL) return (*env)->NewStringUTF(env, "no path");
    const char* p = (*env)->GetStringUTFChars(env, path, NULL);
    const char* err = eh_open(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return err ? (*env)->NewStringUTF(env, err) : NULL;
}

JNIEXPORT jint JNICALL BRIDGE(start)(JNIEnv* env, jclass clazz, jobjectArray args) {
    (void) clazz;
    jsize n = args ? (*env)->GetArrayLength(env, args) : 0;
    char** argv = (char**) calloc((size_t) n + 1, sizeof(char*));
    if (argv == NULL) return -1;
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring) (*env)->GetObjectArrayElement(env, args, i);
        const char* c = s ? (*env)->GetStringUTFChars(env, s, NULL) : "";
        argv[i] = strdup(c ? c : "");
        if (s) {
            (*env)->ReleaseStringUTFChars(env, s, c);
            (*env)->DeleteLocalRef(env, s);
        }
    }
    /* argv stays allocated for the life of the engine: Go keeps its own copies, other engines may not. */
    return eh_start((int) n, argv);
}

JNIEXPORT void JNICALL BRIDGE(stop)(JNIEnv* env, jclass clazz) {
    (void) env; (void) clazz;
    eh_stop();
}
