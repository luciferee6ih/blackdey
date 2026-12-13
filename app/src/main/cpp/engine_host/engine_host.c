#include "engine_host.h"

#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

typedef int (*start_fn)(int, char**);
typedef void (*stop_fn)(void);

static void* g_handle = NULL;
static start_fn g_start = NULL;
static volatile stop_fn g_stop = NULL;
static char g_error[256];

int eh_redirect_output(int out_fd, int err_fd) {
    if (out_fd < 0) return -1;
    if (dup2(out_fd, STDOUT_FILENO) < 0) return -1;
    if (dup2(err_fd >= 0 ? err_fd : out_fd, STDERR_FILENO) < 0) return -1;
    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);
    return 0;
}

int eh_setenv(const char* key, const char* value) {
    if (key == NULL || *key == '\0' || strchr(key, '=') != NULL) return -1;
    return setenv(key, value == NULL ? "" : value, 1);
}

int eh_chdir(const char* path) {
    if (path == NULL || *path == '\0') return -1;
    return chdir(path);
}

const char* eh_open(const char* path) {
    if (g_handle != NULL) return "an engine is already loaded in this process";
    if (path == NULL || path[0] != '/') return "library path must be absolute";
    void* h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (h == NULL) {
        const char* e = dlerror();
        snprintf(g_error, sizeof(g_error), "dlopen: %s", e ? e : "unknown error");
        return g_error;
    }
    start_fn s = (start_fn) dlsym(h, "blackdey_start");
    stop_fn t = (stop_fn) dlsym(h, "blackdey_stop");
    if (s == NULL || t == NULL) {
        dlclose(h);
        return "library does not export blackdey_start / blackdey_stop";
    }
    g_handle = h;
    g_start = s;
    g_stop = t;
    return NULL;
}

int eh_start(int argc, char** argv) {
    if (g_start == NULL) return -1;
    return g_start(argc, argv);
}

void eh_stop(void) {
    stop_fn t = g_stop;
    if (t != NULL) t();
}
