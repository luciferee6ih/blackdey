// Injected into an engine's `package main` by ci/engine-libs/go (via -overlay) when it is built
// with -buildmode=c-shared. It exports the Blackdey engine C ABI:
//
//	int  blackdey_start(int argc, char** argv);  // runs main() with os.Args = argv; returns when main returns
//	void blackdey_stop(void);                    // asks the engine to exit (SIGTERM to its own host process)
//
// The app loads the library in a dedicated host process (one engine per process: two Go runtimes
// cannot share one), so stopping by signal only ever reaches this engine. If main calls os.Exit,
// the host process ends and the app reads that as the engine exiting.

package main

/*
#include <stdlib.h>
extern char **environ;
static char* blackdey_env_at(int i) { return environ == NULL ? NULL : environ[i]; }
*/
import "C"

import (
	"os"
	"runtime"
	"runtime/debug"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"unsafe"
)

// blackdeySyncEnv copies the process environment as it is now into Go. A shared library's Go
// runtime only sees the environment the process started with, but the host sets HOME, TMPDIR and
// the engine's own variables just before blackdey_start. The runtime knobs read at start-up
// (GOGC, GOMEMLIMIT, GOMAXPROCS) are applied directly.
func blackdeySyncEnv() {
	for i := 0; ; i++ {
		p := C.blackdey_env_at(C.int(i))
		if p == nil {
			break
		}
		if k, v, ok := strings.Cut(C.GoString(p), "="); ok && k != "" && os.Getenv(k) != v {
			_ = os.Setenv(k, v)
		}
	}
	if v, err := strconv.Atoi(os.Getenv("GOGC")); err == nil {
		debug.SetGCPercent(v)
	}
	if v, err := strconv.Atoi(os.Getenv("GOMAXPROCS")); err == nil && v > 0 {
		runtime.GOMAXPROCS(v)
	}
	if v := strings.TrimSuffix(os.Getenv("GOMEMLIMIT"), "MiB"); v != "" {
		if n, err := strconv.ParseInt(v, 10, 64); err == nil && n > 0 {
			debug.SetMemoryLimit(n << 20)
		}
	}
}

var blackdeyOnce sync.Once

//export blackdey_start
func blackdey_start(argc C.int, argv **C.char) C.int {
	code := C.int(-1)
	blackdeyOnce.Do(func() {
		n := int(argc)
		args := make([]string, 0, n)
		if n > 0 && argv != nil {
			for _, p := range unsafe.Slice(argv, n) {
				args = append(args, C.GoString(p))
			}
		}
		if len(args) == 0 {
			args = append(args, "engine")
		}
		os.Args = args
		blackdeySyncEnv()
		done := make(chan struct{})
		go func() {
			defer close(done)
			main()
		}()
		<-done
		code = 0
	})
	return code
}

//export blackdey_stop
func blackdey_stop() {
	_ = syscall.Kill(os.Getpid(), syscall.SIGTERM)
}
