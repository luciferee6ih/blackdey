package com.uacspoofer.mobile.engine.host

/**
 * JNI entry to `libblackdey_engine_bridge.so` (src/main/cpp/engine_host). Used only inside an
 * engine host process: it loads one downloaded engine library with dlopen and calls the engine C
 * ABI (`blackdey_start` / `blackdey_stop`), so engine libraries need no JNI of their own.
 */
internal object EngineBridge {
    init {
        System.loadLibrary("blackdey_engine_bridge")
    }

    /** Points stdout at [outFd] and stderr at [errFd] ([errFd] < 0: stderr to [outFd] too). 0 on success. */
    @JvmStatic external fun redirectOutput(outFd: Int, errFd: Int): Int

    @JvmStatic external fun setEnv(key: String, value: String): Int

    @JvmStatic external fun changeDir(path: String): Int

    /** dlopen + symbol lookup; null on success, else the reason. One library per process. */
    @JvmStatic external fun open(path: String): String?

    /** Runs the engine; blocks until it returns. */
    @JvmStatic external fun start(argv: Array<String>): Int

    /** Asks the engine to exit. Any thread. */
    @JvmStatic external fun stop()
}
