/*
 * Loader for in-app engine libraries (see docs/engine-download.md).
 *
 * An engine library exports the Blackdey engine C ABI:
 *     int  blackdey_start(int argc, char** argv);   blocks while the engine runs
 *     void blackdey_stop(void);                     asks it to exit
 * and knows nothing about JNI. One engine per host process.
 */
#ifndef BLACKDEY_ENGINE_HOST_H
#define BLACKDEY_ENGINE_HOST_H

#ifdef __cplusplus
extern "C" {
#endif

/*
 * Points stdout at out_fd and stderr at err_fd (the pipes the app reads the engine's output from);
 * err_fd < 0 sends stderr to out_fd too. 0 on success.
 */
int eh_redirect_output(int out_fd, int err_fd);

/* setenv / chdir for the engine before it starts. 0 on success. */
int eh_setenv(const char* key, const char* value);
int eh_chdir(const char* path);

/*
 * dlopen()s the library at path and resolves both symbols. Returns NULL on success, else a static
 * error text. Only one library per process: a second call fails.
 */
const char* eh_open(const char* path);

/* Calls blackdey_start; returns its result (or -1 when nothing is open). Blocks. */
int eh_start(int argc, char** argv);

/* Calls blackdey_stop when a library is open. Safe from any thread, any number of times. */
void eh_stop(void);

#ifdef __cplusplus
}
#endif
#endif
