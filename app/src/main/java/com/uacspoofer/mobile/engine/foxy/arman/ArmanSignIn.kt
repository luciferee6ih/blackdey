package com.uacspoofer.mobile.engine.foxy.arman

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Steps returned by `GET /api/signin/{id}` as documented in `doc/DASHBOARD.md`.
 */
enum class ArmanSignInStep(val wire: String) {
    WORKING("working"),
    NEED_EMAIL_CODE("need_email_code"),
    NEED_TOTP("need_totp"),
    NEED_UNBLOCK_CODE("need_unblock_code"),
    NEED_CAPTCHA("need_captcha"),
    NEED_EMAIL_LINK("need_email_link"),
    DONE("done"),
    FAILED("failed"),
    CANCELLED("cancelled"),
    UNKNOWN("");

    val isInputRequired: Boolean
        get() = this == NEED_EMAIL_CODE ||
            this == NEED_TOTP ||
            this == NEED_UNBLOCK_CODE ||
            this == NEED_CAPTCHA ||
            this == NEED_EMAIL_LINK

    val isTerminal: Boolean
        get() = this == DONE || this == FAILED || this == CANCELLED

    companion object {
        fun from(raw: String?): ArmanSignInStep =
            entries.firstOrNull { it != UNKNOWN && it.wire == raw } ?: UNKNOWN
    }
}

/**
 * Error codes returned by `GET /api/signin/{id}` as documented in `doc/DASHBOARD.md`.
 */
enum class ArmanSignInErrorCode(val wire: String) {
    NONE(""),
    NO_ACCOUNT("no_account"),
    WRONG_PASSWORD("wrong_password"),
    NO_PASSWORD("no_password"),
    TOO_MANY_ATTEMPTS("too_many_attempts"),
    UNBLOCK_CODE_REJECTED("unblock_code_rejected"),
    WRONG_CODE("wrong_code"),
    WRONG_TOTP("wrong_totp"),
    TOO_MANY_CODES("too_many_codes"),
    TIMED_OUT("timed_out"),
    NETWORK("network"),
    BLOCKED("blocked"),
    TOKEN_BLOCKED("token_blocked"),
    OTHER("__other__");

    /** True when the core suggests using the app's browser WebView sign-in (`POST /api/signin/browser`). */
    val suggestsBrowserSignIn: Boolean
        get() = this == NO_PASSWORD || this == BLOCKED || this == TOKEN_BLOCKED

    companion object {
        fun from(raw: String?): ArmanSignInErrorCode {
            if (raw.isNullOrBlank()) return NONE
            return entries.firstOrNull { it != NONE && it != OTHER && it.wire == raw } ?: OTHER
        }
    }
}

sealed class ArmanSignInUiState {
    data object Idle : ArmanSignInUiState()

    data class Working(
        val signInId: String,
        val message: String = "",
        val passwordAccepted: Boolean = false,
        val isBrowserFlow: Boolean = false,
    ) : ArmanSignInUiState()

    data class AwaitingInput(
        val signInId: String,
        val step: ArmanSignInStep,
        val message: String = "",
        val error: String = "",
        val errorCode: ArmanSignInErrorCode = ArmanSignInErrorCode.NONE,
        val passwordAccepted: Boolean = false,
        val captchaDataUrl: String = "",
        val isBrowserFlow: Boolean = false,
    ) : ArmanSignInUiState()

    data class Done(
        val signInId: String,
        val accountId: String,
        val passwordAccepted: Boolean = false,
    ) : ArmanSignInUiState()

    data class Failed(
        val signInId: String,
        val error: String,
        val errorCode: ArmanSignInErrorCode,
        val passwordAccepted: Boolean = false,
        val suggestBrowserSignIn: Boolean = errorCode.suggestsBrowserSignIn,
    ) : ArmanSignInUiState()

    data class Cancelled(
        val signInId: String = "",
    ) : ArmanSignInUiState()
}

/**
 * Pure state-transition reducer mapping a server `ArmanSignInResponse` to [ArmanSignInUiState].
 */
object ArmanSignInReducer {
    fun reduce(
        signInId: String,
        remote: ArmanSignInResponse,
        isBrowserFlow: Boolean = false,
    ): ArmanSignInUiState {
        val id = remote.id.ifBlank { signInId }
        val step = ArmanSignInStep.from(remote.step)
        val errorCode = ArmanSignInErrorCode.from(remote.errorCode)

        return when {
            step == ArmanSignInStep.DONE -> ArmanSignInUiState.Done(
                signInId = id,
                accountId = remote.accountId,
                passwordAccepted = remote.passwordAccepted,
            )
            step == ArmanSignInStep.CANCELLED -> ArmanSignInUiState.Cancelled(signInId = id)
            step == ArmanSignInStep.FAILED -> ArmanSignInUiState.Failed(
                signInId = id,
                error = remote.error.ifBlank { remote.message },
                errorCode = errorCode,
                passwordAccepted = remote.passwordAccepted,
                suggestBrowserSignIn = errorCode.suggestsBrowserSignIn,
            )
            step.isInputRequired -> ArmanSignInUiState.AwaitingInput(
                signInId = id,
                step = step,
                message = remote.message,
                error = remote.error,
                errorCode = errorCode,
                passwordAccepted = remote.passwordAccepted,
                captchaDataUrl = remote.captcha,
                isBrowserFlow = isBrowserFlow,
            )
            // Initial response from POST /signin may omit `step` until first GET /signin/{id} poll.
            step == ArmanSignInStep.WORKING || step == ArmanSignInStep.UNKNOWN -> ArmanSignInUiState.Working(
                signInId = id,
                message = remote.message,
                passwordAccepted = remote.passwordAccepted,
                isBrowserFlow = isBrowserFlow,
            )
            else -> ArmanSignInUiState.Working(
                signInId = id,
                message = remote.message,
                passwordAccepted = remote.passwordAccepted,
                isBrowserFlow = isBrowserFlow,
            )
        }
    }
}

interface ArmanSignInTransport {
    suspend fun startSignIn(email: String, password: String): ArmanSignInResponse
    suspend fun startReauth(accountId: String): ArmanSignInResponse
    suspend fun startBrowserSignIn(email: String, sessionToken: String): ArmanSignInResponse
    suspend fun getSignIn(id: String): ArmanSignInResponse
    suspend fun submitSignIn(id: String, value: String): ArmanSignInResponse?
    suspend fun cancelSignIn(id: String)
}

class ArmanApiSignInTransport(
    private val api: ArmanApi,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ArmanSignInTransport {
    override suspend fun startSignIn(email: String, password: String): ArmanSignInResponse =
        withContext(ioDispatcher) { api.startSignIn(email, password) }

    override suspend fun startReauth(accountId: String): ArmanSignInResponse =
        withContext(ioDispatcher) { api.startReauthSignIn(accountId) }

    override suspend fun startBrowserSignIn(email: String, sessionToken: String): ArmanSignInResponse =
        withContext(ioDispatcher) { api.startBrowserSignIn(email, sessionToken) }

    override suspend fun getSignIn(id: String): ArmanSignInResponse =
        withContext(ioDispatcher) { api.getSignIn(id) }

    override suspend fun submitSignIn(id: String, value: String): ArmanSignInResponse? =
        withContext(ioDispatcher) { api.submitSignIn(id, value) }

    override suspend fun cancelSignIn(id: String) {
        withContext(ioDispatcher) { api.cancelSignIn(id) }
    }
}

/**
 * Coroutine-driven sign-in state machine orchestrating `POST /api/signin*`, polling
 * `GET /api/signin/{id}`, retrying rejected codes/CAPTCHAs, and cancelling via `DELETE /api/signin/{id}`.
 */
class ArmanSignInStateMachine(
    private val transport: ArmanSignInTransport,
    private val scope: CoroutineScope,
    private val pollIntervalMs: Long = 500L,
) {
    private val mutableState = MutableStateFlow<ArmanSignInUiState>(ArmanSignInUiState.Idle)
    val state: StateFlow<ArmanSignInUiState> = mutableState.asStateFlow()

    private var activeJob: Job? = null
    private var currentSignInId: String = ""
    private var currentBrowserFlow: Boolean = false

    fun startPasswordSignIn(email: String, password: String) {
        launchFlow(isBrowserFlow = false) {
            transport.startSignIn(email, password)
        }
    }

    fun startReauthSignIn(accountId: String) {
        launchFlow(isBrowserFlow = false) {
            transport.startReauth(accountId)
        }
    }

    fun startBrowserSignIn(email: String, sessionToken: String) {
        launchFlow(isBrowserFlow = true) {
            transport.startBrowserSignIn(email, sessionToken)
        }
    }

    fun submitCode(value: String) {
        val current = mutableState.value
        check(current is ArmanSignInUiState.AwaitingInput) {
            "Cannot submit sign-in input in state $current"
        }
        activeJob?.cancel()
        val signInId = current.signInId
        val isBrowser = current.isBrowserFlow
        mutableState.value = ArmanSignInUiState.Working(
            signInId = signInId,
            passwordAccepted = current.passwordAccepted,
            isBrowserFlow = isBrowser,
        )
        activeJob = scope.launch {
            try {
                val immediate = transport.submitSignIn(signInId, value)
                if (immediate != null) {
                    val next = ArmanSignInReducer.reduce(signInId, immediate, isBrowser)
                    mutableState.value = next
                    if (next !is ArmanSignInUiState.Working) return@launch
                }
                pollUntilPauseOrDone(signInId, isBrowser)
            } catch (c: CancellationException) {
                throw c
            } catch (err: Throwable) {
                mutableState.value = ArmanSignInUiState.Failed(
                    signInId = signInId,
                    error = err.message ?: "Sign-in submission failed",
                    errorCode = ArmanSignInErrorCode.NETWORK,
                    passwordAccepted = current.passwordAccepted,
                )
            }
        }
    }

    // TODO: confirm exact value expected by POST /api/signin/{id} for `need_email_link` in internal/service/signin_flow.go.
    fun confirmEmailLink(confirmationValue: String = "ok") {
        submitCode(confirmationValue)
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        val id = currentSignInId
        currentSignInId = ""
        if (id.isNotEmpty()) {
            scope.launch {
                runCatching { transport.cancelSignIn(id) }
            }
        }
        mutableState.value = ArmanSignInUiState.Cancelled(signInId = id)
    }

    fun reset() {
        activeJob?.cancel()
        activeJob = null
        currentSignInId = ""
        currentBrowserFlow = false
        mutableState.value = ArmanSignInUiState.Idle
    }

    private fun launchFlow(
        isBrowserFlow: Boolean,
        starter: suspend () -> ArmanSignInResponse,
    ) {
        activeJob?.cancel()
        currentBrowserFlow = isBrowserFlow
        currentSignInId = ""
        mutableState.value = ArmanSignInUiState.Working(signInId = "", isBrowserFlow = isBrowserFlow)
        activeJob = scope.launch {
            try {
                val initial = starter()
                val id = initial.id
                check(id.isNotBlank()) { "Core returned empty sign-in id" }
                currentSignInId = id
                val firstState = ArmanSignInReducer.reduce(id, initial, isBrowserFlow)
                mutableState.value = firstState
                if (firstState is ArmanSignInUiState.Working) {
                    pollUntilPauseOrDone(id, isBrowserFlow)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (err: Throwable) {
                mutableState.value = ArmanSignInUiState.Failed(
                    signInId = currentSignInId,
                    error = err.message ?: "Sign-in failed",
                    errorCode = ArmanSignInErrorCode.NETWORK,
                )
            }
        }
    }

    private suspend fun pollUntilPauseOrDone(signInId: String, isBrowserFlow: Boolean) {
        while (scope.isActive) {
            val remote = transport.getSignIn(signInId)
            val next = ArmanSignInReducer.reduce(signInId, remote, isBrowserFlow)
            mutableState.value = next
            if (next !is ArmanSignInUiState.Working) return
            if (pollIntervalMs > 0L) delay(pollIntervalMs)
        }
    }
}
