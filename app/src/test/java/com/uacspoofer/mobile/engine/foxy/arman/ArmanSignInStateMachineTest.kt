package com.uacspoofer.mobile.engine.foxy.arman

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArmanSignInStateMachineTest {
    private class FakeSignInTransport : ArmanSignInTransport {
        val startCount = AtomicInteger(0)
        val submittedValues = mutableListOf<Pair<String, String>>()
        val cancelledIds = mutableListOf<String>()

        var onStart: suspend (String, String) -> ArmanSignInResponse = { _, _ ->
            ArmanSignInResponse(id = "signin-1", step = "working")
        }
        var onGet: suspend (String) -> ArmanSignInResponse = { id ->
            ArmanSignInResponse(id = id, step = "done", accountId = "acc-1")
        }
        var onSubmit: suspend (String, String) -> ArmanSignInResponse? = { _, _ -> null }

        override suspend fun startSignIn(email: String, password: String): ArmanSignInResponse {
            startCount.incrementAndGet()
            return onStart(email, password)
        }

        override suspend fun startReauth(accountId: String): ArmanSignInResponse =
            ArmanSignInResponse(id = "reauth-1", step = "working")

        override suspend fun startBrowserSignIn(email: String, sessionToken: String): ArmanSignInResponse =
            ArmanSignInResponse(id = "browser-1", step = "working")

        override suspend fun getSignIn(id: String): ArmanSignInResponse = onGet(id)

        override suspend fun submitSignIn(id: String, value: String): ArmanSignInResponse? {
            submittedValues.add(id to value)
            return onSubmit(id, value)
        }

        override suspend fun cancelSignIn(id: String) {
            cancelledIds.add(id)
        }
    }

    private suspend fun waitUntil(
        timeoutMs: Long = 1_000L,
        predicate: () -> Boolean,
    ) {
        val steps = (timeoutMs / 5L).coerceAtLeast(1L)
        repeat(steps.toInt()) {
            if (predicate()) return
            delay(5L)
        }
        assertTrue("Condition was not met within ${timeoutMs}ms", predicate())
    }

    @Test
    fun handlesEmailCodeTotpUnblockAndCaptchaWithDigitNormalizationAndRetry() = runBlocking {
        val transport = FakeSignInTransport()
        val pollStage = AtomicInteger(0)
        transport.onStart = { _, _ -> ArmanSignInResponse(id = "s-1", step = "working", passwordAccepted = true) }
        transport.onGet = { id ->
            when (pollStage.get()) {
                0 -> ArmanSignInResponse(id = id, step = "need_email_code", passwordAccepted = true)
                1 -> ArmanSignInResponse(
                    id = id,
                    step = "need_email_code",
                    error = "Wrong code",
                    errorCode = "wrong_code",
                    passwordAccepted = true,
                )
                2 -> ArmanSignInResponse(id = id, step = "need_totp", passwordAccepted = true)
                3 -> ArmanSignInResponse(id = id, step = "need_unblock_code", passwordAccepted = true)
                4 -> ArmanSignInResponse(
                    id = id,
                    step = "need_captcha",
                    captcha = "data:image/png;base64,SGVsbG8=",
                    passwordAccepted = true,
                )
                else -> ArmanSignInResponse(id = id, step = "done", accountId = "acc-99", passwordAccepted = true)
            }
        }
        transport.onSubmit = { _, value ->
            when (pollStage.get()) {
                0 -> {
                    assertEquals("123456", value)
                    pollStage.set(1)
                    null
                }
                1 -> {
                    assertEquals("654321", value)
                    pollStage.set(2)
                    null
                }
                2 -> {
                    assertEquals("908172", value)
                    pollStage.set(3)
                    null
                }
                3 -> {
                    assertEquals("UNBLK42", value)
                    pollStage.set(4)
                    null
                }
                4 -> {
                    assertEquals("Cap7a", value)
                    pollStage.set(5)
                    null
                }
                else -> null
            }
        }

        val sm = ArmanSignInStateMachine(
            transport = transport,
            scope = this,
            pollIntervalMs = 5L,
            emailLinkPollIntervalMs = 10L,
        )
        try {
            sm.startPasswordSignIn("user@example.com", "secret-pass")

            waitUntil {
                (sm.state.value as? ArmanSignInUiState.AwaitingInput)?.step == ArmanSignInStep.NEED_EMAIL_CODE
            }
            sm.submitCode("  ۱۲۳۴۵۶ ")

            // Rejected code stays on NEED_EMAIL_CODE without restarting
            waitUntil {
                val st = sm.state.value as? ArmanSignInUiState.AwaitingInput
                st?.step == ArmanSignInStep.NEED_EMAIL_CODE && st.errorCode == ArmanSignInErrorCode.WRONG_CODE
            }
            val wrongState = sm.state.value as ArmanSignInUiState.AwaitingInput
            assertEquals("s-1", wrongState.signInId)
            assertEquals(1, wrongState.failedAttempts)
            assertTrue(wrongState.error.contains("نادرست"))
            assertEquals(1, transport.startCount.get())

            // Retry with Arabic digits
            sm.submitCode(" ٦٥٤ ٣٢١ ")
            waitUntil {
                (sm.state.value as? ArmanSignInUiState.AwaitingInput)?.step == ArmanSignInStep.NEED_TOTP
            }

            sm.submitCode("۹۰۸-۱۷۲")
            waitUntil {
                (sm.state.value as? ArmanSignInUiState.AwaitingInput)?.step == ArmanSignInStep.NEED_UNBLOCK_CODE
            }

            sm.submitCode("UNBLK۴۲")
            waitUntil {
                (sm.state.value as? ArmanSignInUiState.AwaitingInput)?.step == ArmanSignInStep.NEED_CAPTCHA
            }
            val captchaState = sm.state.value as ArmanSignInUiState.AwaitingInput
            assertArrayEquals("Hello".toByteArray(Charsets.UTF_8), captchaState.captchaImageBytes)

            sm.submitCode("  Cap۷a ")
            waitUntil { sm.state.value is ArmanSignInUiState.Done }
            val done = sm.state.value as ArmanSignInUiState.Done
            assertEquals("acc-99", done.accountId)
            assertEquals(1, transport.startCount.get())
        } finally {
            sm.reset()
        }
    }

    @Test
    fun retryOnApiExceptionAndEmptyInputDoesNotRestartSignIn() = runBlocking {
        val transport = FakeSignInTransport()
        transport.onStart = { _, _ -> ArmanSignInResponse(id = "s-retry", step = "need_totp") }
        var attempts = 0
        transport.onSubmit = { _, _ ->
            attempts++
            when (attempts) {
                1 -> throw ArmanApiException(400, "Wrong TOTP", "wrong_totp")
                2 -> throw IOException("temporary socket reset")
                else -> ArmanSignInResponse(id = "s-retry", step = "done", accountId = "acc-ok")
            }
        }

        val sm = ArmanSignInStateMachine(transport = transport, scope = this, pollIntervalMs = 5L)
        try {
            sm.startPasswordSignIn("user@example.com", "pass")
            waitUntil { sm.state.value is ArmanSignInUiState.AwaitingInput }

            // Blank input stays in AwaitingInput without network call
            sm.submitCode("   ")
            val emptyErr = sm.state.value as ArmanSignInUiState.AwaitingInput
            assertEquals(ArmanSignInMessages.EMPTY_CODE_ERROR, emptyErr.error)
            assertEquals(0, transport.submittedValues.size)

            // First server error keeps same signInId and increments failedAttempts
            sm.submitCode("۱۱۱۱۱۱")
            waitUntil {
                val st = sm.state.value as? ArmanSignInUiState.AwaitingInput
                st?.errorCode == ArmanSignInErrorCode.WRONG_TOTP
            }
            val totpErr = sm.state.value as ArmanSignInUiState.AwaitingInput
            assertEquals("s-retry", totpErr.signInId)
            assertEquals(1, totpErr.failedAttempts)
            assertTrue(totpErr.error.contains("احراز هویت دو مرحله‌ای"))

            // Network error also keeps same prompt open
            sm.submitCode("222222")
            waitUntil {
                val st = sm.state.value as? ArmanSignInUiState.AwaitingInput
                st?.errorCode == ArmanSignInErrorCode.NETWORK
            }
            assertEquals(2, (sm.state.value as ArmanSignInUiState.AwaitingInput).failedAttempts)

            // Third try succeeds
            sm.submitCode("333333")
            waitUntil { sm.state.value is ArmanSignInUiState.Done }
            assertEquals(1, transport.startCount.get())
        } finally {
            sm.reset()
        }
    }

    @Test
    fun pollsConfirmationEmailLinkUntilDone() = runBlocking {
        val transport = FakeSignInTransport()
        val polls = AtomicInteger(0)
        transport.onStart = { _, _ -> ArmanSignInResponse(id = "s-link", step = "need_email_link") }
        transport.onGet = { id ->
            if (polls.incrementAndGet() < 3) {
                ArmanSignInResponse(id = id, step = "need_email_link")
            } else {
                ArmanSignInResponse(id = id, step = "done", accountId = "acc-link")
            }
        }

        val sm = ArmanSignInStateMachine(
            transport = transport,
            scope = this,
            pollIntervalMs = 5L,
            emailLinkPollIntervalMs = 10L,
        )
        try {
            sm.startPasswordSignIn("link@example.com", "pass")
            waitUntil {
                (sm.state.value as? ArmanSignInUiState.AwaitingInput)?.step == ArmanSignInStep.NEED_EMAIL_LINK
            }
            waitUntil { sm.state.value is ArmanSignInUiState.Done }
            assertEquals("acc-link", (sm.state.value as ArmanSignInUiState.Done).accountId)
            assertTrue(polls.get() >= 3)
        } finally {
            sm.reset()
        }
    }

    @Test
    fun overallTimeoutFailsWithPersianMessageAndCancelsOnServer() = runBlocking {
        val transport = FakeSignInTransport()
        transport.onStart = { _, _ -> ArmanSignInResponse(id = "s-timeout", step = "working") }
        transport.onGet = { id -> ArmanSignInResponse(id = id, step = "working") }

        val sm = ArmanSignInStateMachine(
            transport = transport,
            scope = this,
            pollIntervalMs = 10L,
            overallTimeoutMs = 45L,
            workingTimeoutMs = 500L,
        )
        try {
            sm.startPasswordSignIn("slow@example.com", "pass")
            waitUntil { sm.state.value is ArmanSignInUiState.Failed }
            val failed = sm.state.value as ArmanSignInUiState.Failed
            assertEquals(ArmanSignInErrorCode.TIMED_OUT, failed.errorCode)
            assertEquals(ArmanSignInMessages.errorFor(ArmanSignInErrorCode.TIMED_OUT), failed.error)
            waitUntil { transport.cancelledIds.contains("s-timeout") }
        } finally {
            sm.reset()
        }
    }

    @Test
    fun cancelStopsPollingAndCancelsServerSession() = runBlocking {
        val transport = FakeSignInTransport()
        transport.onStart = { _, _ -> ArmanSignInResponse(id = "s-cancel", step = "need_email_code") }

        val sm = ArmanSignInStateMachine(transport = transport, scope = this, pollIntervalMs = 5L)
        try {
            sm.startPasswordSignIn("cancel@example.com", "pass")
            waitUntil { sm.state.value is ArmanSignInUiState.AwaitingInput }

            sm.cancel()
            assertTrue(sm.state.value is ArmanSignInUiState.Cancelled)
            waitUntil { transport.cancelledIds.contains("s-cancel") }
        } finally {
            sm.reset()
        }
    }
}
