package com.uacspoofer.mobile.engine.foxy.arman

import java.util.ArrayDeque
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArmanSignInTest {

    @Test
    fun reducer_mapsEveryStepAndErrorCode() {
        val captcha = ArmanSignInReducer.reduce(
            "id1",
            ArmanSignInResponse(
                id = "id1",
                step = "need_captcha",
                message = "Enter letters",
                captcha = "data:image/png;base64,XYZ",
                passwordAccepted = true,
            ),
        )
        assertTrue(captcha is ArmanSignInUiState.AwaitingInput)
        captcha as ArmanSignInUiState.AwaitingInput
        assertEquals(ArmanSignInStep.NEED_CAPTCHA, captcha.step)
        assertEquals("data:image/png;base64,XYZ", captcha.captchaDataUrl)
        assertTrue(captcha.passwordAccepted)

        val blocked = ArmanSignInReducer.reduce(
            "id1",
            ArmanSignInResponse(
                id = "id1",
                step = "failed",
                error = "Fastly blocked",
                errorCode = "blocked",
            ),
        )
        assertTrue(blocked is ArmanSignInUiState.Failed)
        blocked as ArmanSignInUiState.Failed
        assertEquals(ArmanSignInErrorCode.BLOCKED, blocked.errorCode)
        assertTrue(blocked.suggestBrowserSignIn)

        val tokenBlocked = ArmanSignInReducer.reduce(
            "id1",
            ArmanSignInResponse(id = "id1", step = "failed", errorCode = "token_blocked"),
        ) as ArmanSignInUiState.Failed
        assertTrue(tokenBlocked.suggestBrowserSignIn)

        val wrongPw = ArmanSignInReducer.reduce(
            "id1",
            ArmanSignInResponse(id = "id1", step = "failed", errorCode = "wrong_password"),
        ) as ArmanSignInUiState.Failed
        assertFalse(wrongPw.suggestBrowserSignIn)
    }

    @Test
    fun stateMachine_emailCodeRetryThenDone() = runBlocking {
        val transport = FakeSignInTransport().apply {
            startResponse = ArmanSignInResponse(id = "s1", step = "working")
            polls.addLast(ArmanSignInResponse(id = "s1", step = "working"))
            polls.addLast(
                ArmanSignInResponse(
                    id = "s1",
                    step = "need_email_code",
                    message = "Check email",
                    passwordAccepted = true,
                ),
            )
            // After wrong code submission:
            polls.addLast(
                ArmanSignInResponse(
                    id = "s1",
                    step = "need_email_code",
                    message = "Check email",
                    error = "کد تایید نادرست یا منقضی شده است؛ دوباره وارد کنید.",
                    errorCode = "wrong_code",
                    passwordAccepted = true,
                ),
            )
            // After right code submission:
            polls.addLast(ArmanSignInResponse(id = "s1", step = "working", passwordAccepted = true))
            polls.addLast(
                ArmanSignInResponse(
                    id = "s1",
                    step = "done",
                    accountId = "acc-99",
                    passwordAccepted = true,
                ),
            )
        }

        val sm = ArmanSignInStateMachine(transport, this, pollIntervalMs = 5L)
        sm.startPasswordSignIn("user@example.com", "pw")
        waitUntil { sm.state.value is ArmanSignInUiState.AwaitingInput }

        val prompt1 = sm.state.value as ArmanSignInUiState.AwaitingInput
        assertEquals(ArmanSignInStep.NEED_EMAIL_CODE, prompt1.step)
        assertTrue(prompt1.passwordAccepted)

        sm.submitCode("000000")
        waitUntil {
            val v = sm.state.value
            v is ArmanSignInUiState.AwaitingInput && v.errorCode == ArmanSignInErrorCode.WRONG_CODE
        }

        val prompt2 = sm.state.value as ArmanSignInUiState.AwaitingInput
        assertEquals("کد تایید نادرست یا منقضی شده است؛ دوباره وارد کنید.", prompt2.error)
        assertEquals(ArmanSignInErrorCode.WRONG_CODE, prompt2.errorCode)

        sm.submitCode("123456")
        waitUntil { sm.state.value is ArmanSignInUiState.Done }

        val done = sm.state.value as ArmanSignInUiState.Done
        assertEquals("acc-99", done.accountId)
        assertTrue(done.passwordAccepted)
        assertEquals(listOf("000000", "123456"), transport.submittedValues)
    }

    @Test
    fun stateMachine_browserSignInAndCancel() = runBlocking {
        val transport = FakeSignInTransport().apply {
            startResponse = ArmanSignInResponse(id = "b1", step = "working")
            repeat(50) {
                polls.addLast(ArmanSignInResponse(id = "b1", step = "working"))
            }
        }
        val sm = ArmanSignInStateMachine(transport, this, pollIntervalMs = 10L)
        sm.startBrowserSignIn("user@example.com", "a".repeat(64))
        waitUntil {
            val v = sm.state.value
            v is ArmanSignInUiState.Working && v.signInId == "b1" && v.isBrowserFlow
        }

        sm.cancel()
        waitUntil { transport.cancelledIds.contains("b1") }
        assertTrue(sm.state.value is ArmanSignInUiState.Cancelled)
    }

    private suspend fun waitUntil(predicate: () -> Boolean) {
        repeat(200) {
            if (predicate()) return
            kotlinx.coroutines.delay(5L)
        }
        throw AssertionError("Timed out waiting for condition")
    }

    private class FakeSignInTransport : ArmanSignInTransport {
        var startResponse = ArmanSignInResponse(id = "s1", step = "working")
        val polls = ArrayDeque<ArmanSignInResponse>()
        val submittedValues = mutableListOf<String>()
        val cancelledIds = mutableListOf<String>()

        override suspend fun startSignIn(email: String, password: String) = startResponse
        override suspend fun startReauth(accountId: String) = startResponse
        override suspend fun startBrowserSignIn(email: String, sessionToken: String) = startResponse

        override suspend fun getSignIn(id: String): ArmanSignInResponse =
            if (polls.isEmpty()) ArmanSignInResponse(id = id, step = "working") else polls.removeFirst()

        override suspend fun submitSignIn(id: String, value: String): ArmanSignInResponse? {
            submittedValues += value
            return null
        }

        override suspend fun cancelSignIn(id: String) {
            cancelledIds += id
        }
    }
}
