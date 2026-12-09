package com.uacspoofer.mobile.engine.foxy.arman

import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

    val isRetryableInChallenge: Boolean
        get() = this == WRONG_CODE ||
            this == WRONG_TOTP ||
            this == UNBLOCK_CODE_REJECTED ||
            this == NETWORK ||
            this == OTHER ||
            this == NONE

    companion object {
        fun from(raw: String?): ArmanSignInErrorCode {
            if (raw.isNullOrBlank()) return NONE
            return entries.firstOrNull { it != NONE && it != OTHER && it.wire == raw } ?: OTHER
        }
    }
}

object ArmanSignInInput {
    /**
     * Trims whitespace and converts Persian (`۰-۹`) and Arabic-Indic (`٠-٩`) digits to ASCII (`0-9`).
     */
    fun normalizeDigits(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        val sb = StringBuilder(trimmed.length)
        for (ch in trimmed) {
            sb.append(
                when (ch) {
                    in '\u06F0'..'\u06F9' -> ('0'.code + (ch.code - '\u06F0'.code)).toChar()
                    in '\u0660'..'\u0669' -> ('0'.code + (ch.code - '\u0660'.code)).toChar()
                    else -> ch
                },
            )
        }
        return sb.toString()
    }

    fun normalizeChallengeValue(step: ArmanSignInStep, input: String): String {
        val normalized = normalizeDigits(input)
        return when (step) {
            ArmanSignInStep.NEED_EMAIL_CODE,
            ArmanSignInStep.NEED_TOTP -> normalized.filterNot { it.isWhitespace() || it == '-' }
            ArmanSignInStep.NEED_UNBLOCK_CODE -> normalized.filterNot { it.isWhitespace() }
            ArmanSignInStep.NEED_CAPTCHA,
            ArmanSignInStep.NEED_EMAIL_LINK,
            ArmanSignInStep.WORKING,
            ArmanSignInStep.DONE,
            ArmanSignInStep.FAILED,
            ArmanSignInStep.CANCELLED,
            ArmanSignInStep.UNKNOWN -> normalized
        }
    }

    fun decodeCaptchaDataUrl(dataUrl: String): ByteArray? {
        val trimmed = dataUrl.trim()
        if (!trimmed.startsWith("data:", ignoreCase = true)) return null
        val commaIndex = trimmed.indexOf(',')
        if (commaIndex <= 0 || commaIndex >= trimmed.length - 1) return null
        val meta = trimmed.substring(5, commaIndex).lowercase()
        if (!meta.startsWith("image/") || !meta.contains(";base64")) return null
        val base64Part = trimmed.substring(commaIndex + 1).filterNot { it.isWhitespace() }
        if (base64Part.isEmpty()) return null
        return runCatching { Base64.getDecoder().decode(base64Part) }.getOrNull()
    }
}

object ArmanSignInMessages {
    fun instructionFor(step: ArmanSignInStep, serverMessage: String = ""): String = when (step) {
        ArmanSignInStep.WORKING -> "در حال بررسی و ورود به حساب..."
        ArmanSignInStep.NEED_EMAIL_CODE -> "کد تایید ارسال‌شده به ایمیل خود را وارد کنید."
        ArmanSignInStep.NEED_TOTP -> "کد احراز هویت دو مرحله‌ای (TOTP) را وارد کنید."
        ArmanSignInStep.NEED_UNBLOCK_CODE -> "کد رفع مسدودیت ارسال‌شده به ایمیل خود را وارد کنید."
        ArmanSignInStep.NEED_CAPTCHA -> "نویسه‌های داخل تصویر امنیتی را وارد کنید."
        ArmanSignInStep.NEED_EMAIL_LINK -> "لینک تایید به ایمیل شما ارسال شد؛ پس از باز کردن آن کمی صبر کنید."
        ArmanSignInStep.DONE -> "ورود با موفقیت انجام شد."
        ArmanSignInStep.FAILED -> "ورود ناموفق بود."
        ArmanSignInStep.CANCELLED -> "ورود لغو شد."
        ArmanSignInStep.UNKNOWN -> serverMessage.ifBlank { "در حال پردازش..." }
    }

    fun errorFor(errorCode: ArmanSignInErrorCode, serverError: String = ""): String = when (errorCode) {
        ArmanSignInErrorCode.NONE -> ""
        ArmanSignInErrorCode.NO_ACCOUNT -> "حساب فایرفاکس با این ایمیل یافت نشد."
        ArmanSignInErrorCode.WRONG_PASSWORD -> "ایمیل یا گذرواژه نادرست است."
        ArmanSignInErrorCode.NO_PASSWORD -> "این حساب گذرواژه ندارد؛ از ورود با مرورگر استفاده کنید."
        ArmanSignInErrorCode.TOO_MANY_ATTEMPTS -> "تعداد تلاش‌های ورود بیش از حد مجاز است؛ کمی بعد دوباره تلاش کنید."
        ArmanSignInErrorCode.UNBLOCK_CODE_REJECTED -> "کد رفع مسدودیت نادرست یا منقضی شده است؛ دوباره وارد کنید."
        ArmanSignInErrorCode.WRONG_CODE -> "کد تایید نادرست یا منقضی شده است؛ دوباره وارد کنید."
        ArmanSignInErrorCode.WRONG_TOTP -> "کد احراز هویت دو مرحله‌ای نادرست است؛ دوباره وارد کنید."
        ArmanSignInErrorCode.TOO_MANY_CODES -> "تعداد کدهای اشتباه بیش از حد مجاز بود؛ ورود را از ابتدا آغاز کنید."
        ArmanSignInErrorCode.TIMED_OUT -> "مهلت ورود به پایان رسید؛ لطفاً دوباره تلاش کنید."
        ArmanSignInErrorCode.NETWORK -> "خطای شبکه رخ داد؛ اتصال را بررسی کرده و دوباره تلاش کنید."
        ArmanSignInErrorCode.BLOCKED -> "درخواست ورود توسط سامانه امنیتی مسدود شد؛ از ورود با مرورگر استفاده کنید."
        ArmanSignInErrorCode.TOKEN_BLOCKED -> "دریافت توکن مسدود شد؛ از ورود با مرورگر استفاده کنید."
        ArmanSignInErrorCode.OTHER -> serverError.ifBlank { "خطایی در فرایند ورود رخ داد." }
    }

    const val EMPTY_CODE_ERROR = "لطفاً کد خواسته‌شده را وارد کنید."
    const val EMPTY_CAPTCHA_ERROR = "لطفاً متن تصویر امنیتی را وارد کنید."
    const val EMPTY_CREDENTIALS_ERROR = "ایمیل و گذرواژه را وارد کنید."
    const val EMPTY_SIGN_IN_ID_ERROR = "شناسه ورود از هسته دریافت نشد."
    const val SIGN_IN_SESSION_EXPIRED = "نشست ورود منقضی شده است؛ دوباره تلاش کنید."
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
        val failedAttempts: Int = 0,
    ) : ArmanSignInUiState() {
        val captchaImageBytes: ByteArray?
            get() = ArmanSignInInput.decodeCaptchaDataUrl(captchaDataUrl)
    }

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
            step == ArmanSignInStep.FAILED -> {
                val rawError = remote.error.ifBlank { remote.message }
                val localizedError = ArmanSignInMessages.errorFor(errorCode, rawError)
                    .ifBlank { ArmanSignInMessages.instructionFor(ArmanSignInStep.FAILED) }
                ArmanSignInUiState.Failed(
                    signInId = id,
                    error = localizedError,
                    errorCode = errorCode,
                    passwordAccepted = remote.passwordAccepted,
                    suggestBrowserSignIn = errorCode.suggestsBrowserSignIn,
                )
            }
            step.isInputRequired -> {
                val localizedError = when {
                    errorCode != ArmanSignInErrorCode.NONE ->
                        ArmanSignInMessages.errorFor(errorCode, remote.error)
                    remote.error.isNotBlank() -> remote.error
                    else -> ""
                }
                ArmanSignInUiState.AwaitingInput(
                    signInId = id,
                    step = step,
                    message = ArmanSignInMessages.instructionFor(step, remote.message),
                    error = localizedError,
                    errorCode = errorCode,
                    passwordAccepted = remote.passwordAccepted,
                    captchaDataUrl = remote.captcha,
                    isBrowserFlow = isBrowserFlow,
                )
            }
            // Initial response from POST /signin may omit `step` until first GET /signin/{id} poll.
            step == ArmanSignInStep.WORKING || step == ArmanSignInStep.UNKNOWN -> ArmanSignInUiState.Working(
                signInId = id,
                message = ArmanSignInMessages.instructionFor(step, remote.message),
                passwordAccepted = remote.passwordAccepted,
                isBrowserFlow = isBrowserFlow,
            )
            else -> ArmanSignInUiState.Working(
                signInId = id,
                message = ArmanSignInMessages.instructionFor(step, remote.message),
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
 * `GET /api/signin/{id}`, retrying rejected codes/CAPTCHAs without restarting, polling
 * confirmation link waits, enforcing timeouts, normalizing digits, and cancelling via `DELETE /api/signin/{id}`.
 *
 * Passwords are never stored in state or retained across retries.
 */
class ArmanSignInStateMachine(
    private val transport: ArmanSignInTransport,
    private val scope: CoroutineScope,
    private val pollIntervalMs: Long = 500L,
    private val emailLinkPollIntervalMs: Long = 2_000L,
    private val overallTimeoutMs: Long = DEFAULT_OVERALL_TIMEOUT_MS,
    private val workingTimeoutMs: Long = DEFAULT_WORKING_TIMEOUT_MS,
    private val maxTransientPollErrors: Int = DEFAULT_MAX_TRANSIENT_POLL_ERRORS,
) {
    private val mutableState = MutableStateFlow<ArmanSignInUiState>(ArmanSignInUiState.Idle)
    val state: StateFlow<ArmanSignInUiState> = mutableState.asStateFlow()

    private var activeJob: Job? = null
    private var timeoutJob: Job? = null
    private var currentSignInId: String = ""
    private var currentBrowserFlow: Boolean = false
    @Volatile private var cancelledByUser: Boolean = false

    fun startPasswordSignIn(email: String, password: String) {
        val trimmedEmail = email.trim()
        if (trimmedEmail.isEmpty() || password.isEmpty()) {
            cancelTimersAndJobs()
            mutableState.value = ArmanSignInUiState.Failed(
                signInId = "",
                error = ArmanSignInMessages.EMPTY_CREDENTIALS_ERROR,
                errorCode = ArmanSignInErrorCode.WRONG_PASSWORD,
            )
            return
        }
        launchFlow(isBrowserFlow = false) {
            transport.startSignIn(trimmedEmail, password)
        }
    }

    fun startReauthSignIn(accountId: String) {
        launchFlow(isBrowserFlow = false) {
            transport.startReauth(accountId)
        }
    }

    fun startBrowserSignIn(email: String, sessionToken: String) {
        launchFlow(isBrowserFlow = true) {
            transport.startBrowserSignIn(email.trim(), sessionToken)
        }
    }

    fun submitCode(value: String) {
        val current = mutableState.value
        check(current is ArmanSignInUiState.AwaitingInput) {
            "Cannot submit sign-in input in state $current"
        }
        val normalizedValue = ArmanSignInInput.normalizeChallengeValue(current.step, value)
        if (current.step != ArmanSignInStep.NEED_EMAIL_LINK && normalizedValue.isEmpty()) {
            val validationError = if (current.step == ArmanSignInStep.NEED_CAPTCHA) {
                ArmanSignInMessages.EMPTY_CAPTCHA_ERROR
            } else {
                ArmanSignInMessages.EMPTY_CODE_ERROR
            }
            mutableState.value = current.copy(
                error = validationError,
                errorCode = ArmanSignInErrorCode.OTHER,
            )
            return
        }

        activeJob?.cancel()
        val signInId = current.signInId
        val isBrowser = current.isBrowserFlow
        mutableState.value = ArmanSignInUiState.Working(
            signInId = signInId,
            message = ArmanSignInMessages.instructionFor(ArmanSignInStep.WORKING),
            passwordAccepted = current.passwordAccepted,
            isBrowserFlow = isBrowser,
        )
        activeJob = scope.launch {
            try {
                val immediate = transport.submitSignIn(signInId, normalizedValue)
                if (immediate != null) {
                    val next = ArmanSignInReducer.reduce(signInId, immediate, isBrowser)
                    when (next) {
                        is ArmanSignInUiState.AwaitingInput -> {
                            val updated = next.copy(
                                failedAttempts = if (next.error.isNotBlank() || next.errorCode != ArmanSignInErrorCode.NONE) {
                                    current.failedAttempts + 1
                                } else {
                                    current.failedAttempts
                                },
                            )
                            mutableState.value = updated
                            if (updated.step == ArmanSignInStep.NEED_EMAIL_LINK) {
                                pollEmailLink(signInId, isBrowser, updated)
                            }
                            return@launch
                        }
                        is ArmanSignInUiState.Working -> {
                            mutableState.value = next
                        }
                        else -> {
                            finishTerminal(next)
                            return@launch
                        }
                    }
                }
                pollUntilPauseOrDone(signInId, isBrowser, current.failedAttempts)
            } catch (c: CancellationException) {
                throw c
            } catch (err: ArmanApiException) {
                handleSubmitApiError(current, err)
            } catch (err: Throwable) {
                val retryable = current.copy(
                    error = ArmanSignInMessages.errorFor(ArmanSignInErrorCode.NETWORK, err.message.orEmpty()),
                    errorCode = ArmanSignInErrorCode.NETWORK,
                    failedAttempts = current.failedAttempts + 1,
                )
                mutableState.value = retryable
                if (current.step == ArmanSignInStep.NEED_EMAIL_LINK) {
                    pollEmailLink(signInId, isBrowser, retryable)
                }
            }
        }
    }

    // TODO: confirm exact value expected by POST /api/signin/{id} for `need_email_link` in internal/service/signin_flow.go.
    fun confirmEmailLink(confirmationValue: String = "ok") {
        submitCode(confirmationValue)
    }

    fun cancel() {
        cancelledByUser = true
        val id = currentSignInId
        currentSignInId = ""
        cancelTimersAndJobs()
        if (id.isNotEmpty()) {
            scope.launch {
                runCatching { transport.cancelSignIn(id) }
            }
        }
        mutableState.value = ArmanSignInUiState.Cancelled(signInId = id)
    }

    fun reset() {
        cancelledByUser = true
        currentSignInId = ""
        currentBrowserFlow = false
        cancelTimersAndJobs()
        mutableState.value = ArmanSignInUiState.Idle
    }

    private fun launchFlow(
        isBrowserFlow: Boolean,
        starter: suspend () -> ArmanSignInResponse,
    ) {
        cancelTimersAndJobs()
        cancelledByUser = false
        currentBrowserFlow = isBrowserFlow
        currentSignInId = ""
        mutableState.value = ArmanSignInUiState.Working(
            signInId = "",
            message = ArmanSignInMessages.instructionFor(ArmanSignInStep.WORKING),
            isBrowserFlow = isBrowserFlow,
        )
        startOverallTimeoutWatchdog()
        activeJob = scope.launch {
            try {
                val initial = starter()
                val id = initial.id
                if (id.isBlank()) {
                    finishTerminal(
                        ArmanSignInUiState.Failed(
                            signInId = "",
                            error = ArmanSignInMessages.EMPTY_SIGN_IN_ID_ERROR,
                            errorCode = ArmanSignInErrorCode.OTHER,
                        ),
                    )
                    return@launch
                }
                if (cancelledByUser || !isActive) {
                    withContext(NonCancellable) {
                        runCatching { transport.cancelSignIn(id) }
                    }
                    return@launch
                }
                currentSignInId = id
                val firstState = ArmanSignInReducer.reduce(id, initial, isBrowserFlow)
                when (firstState) {
                    is ArmanSignInUiState.Working -> {
                        mutableState.value = firstState
                        pollUntilPauseOrDone(id, isBrowserFlow)
                    }
                    is ArmanSignInUiState.AwaitingInput -> {
                        mutableState.value = firstState
                        if (firstState.step == ArmanSignInStep.NEED_EMAIL_LINK) {
                            pollEmailLink(id, isBrowserFlow, firstState)
                        }
                    }
                    else -> finishTerminal(firstState)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (err: ArmanApiException) {
                val code = ArmanSignInErrorCode.from(err.errorCode)
                finishTerminal(
                    ArmanSignInUiState.Failed(
                        signInId = currentSignInId,
                        error = ArmanSignInMessages.errorFor(code, err.message),
                        errorCode = code,
                    ),
                )
            } catch (err: Throwable) {
                finishTerminal(
                    ArmanSignInUiState.Failed(
                        signInId = currentSignInId,
                        error = ArmanSignInMessages.errorFor(ArmanSignInErrorCode.NETWORK, err.message.orEmpty()),
                        errorCode = ArmanSignInErrorCode.NETWORK,
                    ),
                )
            }
        }
    }

    private suspend fun handleSubmitApiError(
        previous: ArmanSignInUiState.AwaitingInput,
        err: ArmanApiException,
    ) {
        val code = ArmanSignInErrorCode.from(err.errorCode)
        if (err.httpStatus == 404 || err.httpStatus == 410) {
            finishTerminal(
                ArmanSignInUiState.Failed(
                    signInId = previous.signInId,
                    error = ArmanSignInMessages.SIGN_IN_SESSION_EXPIRED,
                    errorCode = ArmanSignInErrorCode.TIMED_OUT,
                    passwordAccepted = previous.passwordAccepted,
                ),
            )
            return
        }
        if (code.isRetryableInChallenge && err.httpStatus in 400..599) {
            val localized = ArmanSignInMessages.errorFor(code, err.message).ifBlank { err.message }
            val next = previous.copy(
                error = localized,
                errorCode = code,
                failedAttempts = previous.failedAttempts + 1,
            )
            mutableState.value = next
            if (previous.step == ArmanSignInStep.NEED_EMAIL_LINK) {
                pollEmailLink(previous.signInId, previous.isBrowserFlow, next)
            }
            return
        }
        finishTerminal(
            ArmanSignInUiState.Failed(
                signInId = previous.signInId,
                error = ArmanSignInMessages.errorFor(code, err.message),
                errorCode = code,
                passwordAccepted = previous.passwordAccepted,
            ),
        )
    }

    private suspend fun pollUntilPauseOrDone(
        signInId: String,
        isBrowserFlow: Boolean,
        previousFailedAttempts: Int = 0,
    ) {
        val completedWithinLimit = withTimeoutOrNull(workingTimeoutMs) {
            var consecutiveErrors = 0
            while (coroutineContext.isActive && !cancelledByUser) {
                val remote = try {
                    val res = transport.getSignIn(signInId)
                    consecutiveErrors = 0
                    res
                } catch (c: CancellationException) {
                    throw c
                } catch (err: ArmanApiException) {
                    if (isFatalPollApiError(err)) {
                        val code = if (err.httpStatus == 404 || err.httpStatus == 410) {
                            ArmanSignInErrorCode.TIMED_OUT
                        } else {
                            ArmanSignInErrorCode.from(err.errorCode)
                        }
                        val msg = if (err.httpStatus == 404 || err.httpStatus == 410) {
                            ArmanSignInMessages.SIGN_IN_SESSION_EXPIRED
                        } else {
                            ArmanSignInMessages.errorFor(code, err.message)
                        }
                        finishTerminal(
                            ArmanSignInUiState.Failed(
                                signInId = signInId,
                                error = msg,
                                errorCode = code,
                            ),
                        )
                        return@withTimeoutOrNull true
                    }
                    consecutiveErrors++
                    if (consecutiveErrors > maxTransientPollErrors) {
                        val code = ArmanSignInErrorCode.from(err.errorCode)
                            .let { if (it == ArmanSignInErrorCode.NONE) ArmanSignInErrorCode.NETWORK else it }
                        finishTerminal(
                            ArmanSignInUiState.Failed(
                                signInId = signInId,
                                error = ArmanSignInMessages.errorFor(code, err.message),
                                errorCode = code,
                            ),
                        )
                        return@withTimeoutOrNull true
                    }
                    if (pollIntervalMs > 0L) delay(pollIntervalMs)
                    continue
                } catch (err: Throwable) {
                    consecutiveErrors++
                    if (consecutiveErrors > maxTransientPollErrors) {
                        finishTerminal(
                            ArmanSignInUiState.Failed(
                                signInId = signInId,
                                error = ArmanSignInMessages.errorFor(
                                    ArmanSignInErrorCode.NETWORK,
                                    err.message.orEmpty(),
                                ),
                                errorCode = ArmanSignInErrorCode.NETWORK,
                            ),
                        )
                        return@withTimeoutOrNull true
                    }
                    if (pollIntervalMs > 0L) delay(pollIntervalMs)
                    continue
                }

                val next = ArmanSignInReducer.reduce(signInId, remote, isBrowserFlow)
                when (next) {
                    is ArmanSignInUiState.Working -> {
                        mutableState.value = next
                        if (pollIntervalMs > 0L) delay(pollIntervalMs)
                    }
                    is ArmanSignInUiState.AwaitingInput -> {
                        val hasErr = next.error.isNotBlank() || next.errorCode != ArmanSignInErrorCode.NONE
                        val updated = next.copy(
                            failedAttempts = if (hasErr) previousFailedAttempts + 1 else previousFailedAttempts,
                        )
                        mutableState.value = updated
                        if (updated.step == ArmanSignInStep.NEED_EMAIL_LINK) {
                            pollEmailLink(signInId, isBrowserFlow, updated)
                        }
                        return@withTimeoutOrNull true
                    }
                    else -> {
                        finishTerminal(next)
                        return@withTimeoutOrNull true
                    }
                }
            }
            true
        }
        if (completedWithinLimit == null && !cancelledByUser) {
            handleTimeoutForId(signInId)
        }
    }

    private suspend fun pollEmailLink(
        signInId: String,
        isBrowserFlow: Boolean,
        initialState: ArmanSignInUiState.AwaitingInput,
    ) {
        var currentState = initialState
        var consecutiveErrors = 0
        while (scope.isActive && !cancelledByUser) {
            if (emailLinkPollIntervalMs > 0L) delay(emailLinkPollIntervalMs)
            if (!scope.isActive || cancelledByUser) return
            val remote = try {
                val res = transport.getSignIn(signInId)
                consecutiveErrors = 0
                res
            } catch (c: CancellationException) {
                throw c
            } catch (err: ArmanApiException) {
                if (isFatalPollApiError(err)) {
                    val code = if (err.httpStatus == 404 || err.httpStatus == 410) {
                        ArmanSignInErrorCode.TIMED_OUT
                    } else {
                        ArmanSignInErrorCode.from(err.errorCode)
                    }
                    val msg = if (err.httpStatus == 404 || err.httpStatus == 410) {
                        ArmanSignInMessages.SIGN_IN_SESSION_EXPIRED
                    } else {
                        ArmanSignInMessages.errorFor(code, err.message)
                    }
                    finishTerminal(
                        ArmanSignInUiState.Failed(
                            signInId = signInId,
                            error = msg,
                            errorCode = code,
                            passwordAccepted = currentState.passwordAccepted,
                        ),
                    )
                    return
                }
                consecutiveErrors++
                if (consecutiveErrors > maxTransientPollErrors) {
                    finishTerminal(
                        ArmanSignInUiState.Failed(
                            signInId = signInId,
                            error = ArmanSignInMessages.errorFor(ArmanSignInErrorCode.NETWORK, err.message),
                            errorCode = ArmanSignInErrorCode.NETWORK,
                            passwordAccepted = currentState.passwordAccepted,
                        ),
                    )
                    return
                }
                continue
            } catch (err: Throwable) {
                consecutiveErrors++
                if (consecutiveErrors > maxTransientPollErrors) {
                    finishTerminal(
                        ArmanSignInUiState.Failed(
                            signInId = signInId,
                            error = ArmanSignInMessages.errorFor(
                                ArmanSignInErrorCode.NETWORK,
                                err.message.orEmpty(),
                            ),
                            errorCode = ArmanSignInErrorCode.NETWORK,
                            passwordAccepted = currentState.passwordAccepted,
                        ),
                    )
                    return
                }
                continue
            }

            val next = ArmanSignInReducer.reduce(signInId, remote, isBrowserFlow)
            when (next) {
                is ArmanSignInUiState.AwaitingInput -> {
                    val preserved = next.copy(failedAttempts = currentState.failedAttempts)
                    currentState = preserved
                    mutableState.value = preserved
                    if (preserved.step != ArmanSignInStep.NEED_EMAIL_LINK) {
                        return
                    }
                }
                is ArmanSignInUiState.Working -> {
                    mutableState.value = next
                    pollUntilPauseOrDone(signInId, isBrowserFlow, currentState.failedAttempts)
                    return
                }
                else -> {
                    finishTerminal(next)
                    return
                }
            }
        }
    }

    private fun startOverallTimeoutWatchdog() {
        timeoutJob?.cancel()
        if (overallTimeoutMs <= 0L) return
        timeoutJob = scope.launch {
            delay(overallTimeoutMs)
            handleTimeoutForId(currentSignInId)
        }
    }

    private fun handleTimeoutForId(signInId: String) {
        if (cancelledByUser) return
        val current = mutableState.value
        if (current is ArmanSignInUiState.Done ||
            current is ArmanSignInUiState.Failed ||
            current is ArmanSignInUiState.Cancelled ||
            current is ArmanSignInUiState.Idle
        ) {
            return
        }
        val passwordAccepted = when (current) {
            is ArmanSignInUiState.Working -> current.passwordAccepted
            is ArmanSignInUiState.AwaitingInput -> current.passwordAccepted
            else -> false
        }
        val idToCancel = signInId.ifBlank { currentSignInId }
        currentSignInId = ""
        activeJob?.cancel()
        activeJob = null
        timeoutJob?.cancel()
        timeoutJob = null
        if (idToCancel.isNotEmpty()) {
            scope.launch {
                runCatching { transport.cancelSignIn(idToCancel) }
            }
        }
        mutableState.value = ArmanSignInUiState.Failed(
            signInId = idToCancel,
            error = ArmanSignInMessages.errorFor(ArmanSignInErrorCode.TIMED_OUT),
            errorCode = ArmanSignInErrorCode.TIMED_OUT,
            passwordAccepted = passwordAccepted,
        )
    }

    private fun finishTerminal(terminalState: ArmanSignInUiState) {
        timeoutJob?.cancel()
        timeoutJob = null
        currentSignInId = ""
        mutableState.value = terminalState
    }

    private fun cancelTimersAndJobs() {
        timeoutJob?.cancel()
        timeoutJob = null
        activeJob?.cancel()
        activeJob = null
    }

    private fun isFatalPollApiError(err: ArmanApiException): Boolean {
        if (err.httpStatus == 404 || err.httpStatus == 410) return true
        if (err.httpStatus in 400..499 && err.httpStatus != 406 && err.httpStatus != 429) {
            val code = ArmanSignInErrorCode.from(err.errorCode)
            return !code.isRetryableInChallenge
        }
        return false
    }

    companion object {
        const val DEFAULT_OVERALL_TIMEOUT_MS = 15 * 60 * 1000L
        const val DEFAULT_WORKING_TIMEOUT_MS = 3 * 60 * 1000L
        const val DEFAULT_MAX_TRANSIENT_POLL_ERRORS = 5
    }
}
