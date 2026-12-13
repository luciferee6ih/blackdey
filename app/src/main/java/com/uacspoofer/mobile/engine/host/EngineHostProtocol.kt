package com.uacspoofer.mobile.engine.host

import android.os.IBinder

/**
 * Binder calls between the app and an engine host process. Plain transaction codes over
 * [android.os.Binder] (no AIDL); both sides live in this app, so the layout below is the contract.
 *
 * Host binder (returned by [EngineHostService.onBind]):
 *  - [PING]   → reply: int pid, int used (1 once an engine was started in this process)
 *  - [START]  data: String libPath (the encrypted .bde file), String sha256 and long size (of the
 *             plain library), String workDir (may be ""),
 *             int argc, argc × String, int envCount, envCount × (String key, String value),
 *             ParcelFileDescriptor out (write end of the stdout pipe), int hasErr,
 *             [ParcelFileDescriptor err (write end of the stderr pipe) when hasErr == 1],
 *             IBinder callback
 *             → reply: int status ([OK] or an error code below), String message
 *  - [STOP]   asks the engine to exit (blackdey_stop) → empty reply
 *  - [KILL]   the host process ends itself right after replying
 *
 * Callback binder (app side, passed in START):
 *  - [EXITED] oneway, data: int exit code; sent when blackdey_start returns, just before the host
 *             process ends itself.
 */
internal object EngineHostProtocol {
    const val DESCRIPTOR = "com.uacspoofer.mobile.engine.host.EngineHost"
    const val CALLBACK_DESCRIPTOR = "com.uacspoofer.mobile.engine.host.EngineHostCallback"

    const val PING = IBinder.FIRST_CALL_TRANSACTION
    const val START = IBinder.FIRST_CALL_TRANSACTION + 1
    const val STOP = IBinder.FIRST_CALL_TRANSACTION + 2
    const val KILL = IBinder.FIRST_CALL_TRANSACTION + 3

    const val EXITED = IBinder.FIRST_CALL_TRANSACTION

    const val OK = 0
    const val ERR_USED = 1
    const val ERR_SIZE = 2
    const val ERR_HASH = 3
    const val ERR_LOAD = 4
    const val ERR_BAD_REQUEST = 5
    /** The stored (encrypted) engine could not be decrypted: wrong key or a changed file. */
    const val ERR_DECRYPT = 6

    /** Exit code reported when the host process died without saying how (killed, crashed). */
    const val EXIT_KILLED = 137
}
