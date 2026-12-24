package com.moneylens.app.buddy

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.net.SocketTimeoutException

class BuddyAssistantAdapterTest {
    private val enVi = BuddyTranslationDirection.EN_VI

    private class MockApi(
        private val reply: suspend () -> Response<BuddyAssistantResponse>
    ) : BuddyAssistantApi {
        val requests = mutableListOf<BuddyAssistantRequest>()

        override suspend fun submit(
            authorization: String,
            request: BuddyAssistantRequest
        ): Response<BuddyAssistantResponse> {
            assertEquals("Bearer test-session", authorization)
            requests.add(request)
            return reply()
        }
    }

    @Test
    fun offlineAndMissingSessionNeverAcquireTransport() = runBlocking {
        val offline = BuddyAssistantAdapter(false, { error("network") }, { error("session") })
        val preview = offline.respond(BuddyAssistantMode.TRANSLATE, "Good morning", enVi)
        assertTrue(preview is BuddyAssistantResult.Reply)

        val signedOut = BuddyAssistantAdapter(true, { error("network") }, { null })
        val denied = signedOut.respond(BuddyAssistantMode.CHAT, "Hello", enVi)
        assertTrue(denied is BuddyAssistantResult.Unsupported)
    }

    @Test
    fun chatIncludesOnlyRecentBoundedExchangesAndLimitsReply() = runBlocking {
        val api = MockApi { Response.success(BuddyAssistantResponse("x".repeat(2000))) }
        val history = (1..5).map { BuddyExchange("prompt $it", "$it" + "a".repeat(800)) }
        val result = adapter(api).respond(BuddyAssistantMode.CHAT, "Follow up", enVi, history)
        val request = api.requests.single()
        assertEquals("chat", request.mode)
        assertNull(request.targetLanguage)
        assertEquals(384, request.maxOutputTokens)
        assertEquals(
            listOf("user", "assistant", "user", "assistant", "user", "assistant", "user"),
            request.messages.map { it.role }
        )
        assertEquals("prompt 3", request.messages.first().text)
        assertEquals(400, request.messages[1].text.length)
        assertEquals("Follow up", request.messages.last().text)
        assertEquals(1500, (result as BuddyAssistantResult.Reply).text.length)
    }

    @Test
    fun translationSendsFreeTextAndTargetWithoutHistory() = runBlocking {
        val api = MockApi { Response.success(BuddyAssistantResponse("Cửa mở lúc mười giờ.")) }
        val result = adapter(api).respond(
            BuddyAssistantMode.TRANSLATE, "The door opens at ten.", enVi,
            listOf(BuddyExchange("Old prompt", "Old answer"))
        )
        val request = api.requests.single()
        assertEquals("translate", request.mode)
        assertEquals("vi", request.targetLanguage)
        assertEquals(listOf(BuddyMessage("user", "The door opens at ten.")), request.messages)
        assertEquals("Cửa mở lúc mười giờ.", (result as BuddyAssistantResult.Reply).text)
        assertEquals(enVi.outputLocale, result.locale)
    }

    @Test
    fun invalidInputAndEmptyReplyAreHandled() = runBlocking {
        val api = MockApi { Response.success(BuddyAssistantResponse("  ")) }
        val adapter = adapter(api)
        assertTrue(adapter.respond(BuddyAssistantMode.CHAT, " ", enVi) is BuddyAssistantResult.Unsupported)
        assertTrue(adapter.respond(BuddyAssistantMode.CHAT, "x".repeat(1001), enVi) is BuddyAssistantResult.Unsupported)
        assertTrue(api.requests.isEmpty())
        assertTrue(adapter.respond(BuddyAssistantMode.CHAT, "Hello", enVi) is BuddyAssistantResult.Unsupported)
        assertEquals(1, api.requests.size)
    }

    @Test
    fun rateLimitUnavailableAndTimeoutReturnDistinctErrorsWithOneAttempt() = runBlocking {
        val rateLimited = MockApi { Response.error(429, "".toResponseBody()) }
        val unavailable = MockApi { Response.error(503, "".toResponseBody()) }
        val timedOut = MockApi { throw SocketTimeoutException() }
        val errors = listOf(rateLimited, unavailable, timedOut).map { api ->
            val result = adapter(api).respond(BuddyAssistantMode.TRANSLATE, "Hello", enVi)
            assertEquals(1, api.requests.size)
            (result as BuddyAssistantResult.Unsupported).message
        }
        assertEquals(3, errors.toSet().size)
    }

    @Test
    fun cancellingCallerCancelsSuspendedTransportWithoutPublishingAResult() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val api = MockApi {
            entered.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val job = launch {
            adapter(api).respond(BuddyAssistantMode.CHAT, "Hello", enVi)
            error("Cancelled call returned a reply")
        }
        entered.await()
        job.cancelAndJoin()
        assertTrue(cancelled.isCompleted)
        assertEquals(1, api.requests.size)
    }

    @Test
    fun chatFlowMockExcludesLocalAndOtherAccountHistoryFromOnlinePayload() = runBlocking {
        val api = MockApi { Response.success(BuddyAssistantResponse("Câu trả lời giả lập")) }
        val local = BuddyChatTurn("Tôi đã chi 500.000đ", BuddyAssistantResult.Reply("Đã chi 500.000đ", java.util.Locale.forLanguageTag("vi-VN")))
        val oldAccount = mutableListOf(BuddyChatTurn("Tài khoản cũ", BuddyAssistantResult.Reply("Dữ liệu cũ", java.util.Locale.forLanguageTag("vi-VN")), true))
        oldAccount.clear() // The screen clears both histories when loginId changes.
        val current = listOf(local, BuddyChatTurn("Quy tắc 50/30/20 là gì?", BuddyAssistantResult.Reply("Quy tắc giả lập", java.util.Locale.forLanguageTag("vi-VN")), true))
        assertEquals(BuddyFinancialAssistant.Topic.GENERAL, BuddyFinancialAssistant.classify("Vì sao nên lập ngân sách?"))
        adapter(api).respond(BuddyAssistantMode.CHAT, "Vì sao nên lập ngân sách?", enVi,
            buddyOnlineHistory(oldAccount + current))
        val payload = api.requests.single()
        assertEquals(384, payload.maxOutputTokens)
        assertEquals(listOf("user", "assistant", "user"), payload.messages.map { it.role })
        assertEquals("Quy tắc 50/30/20 là gì?", payload.messages.first().text)
        assertTrue(payload.messages.none { it.text.contains("500.000") || it.text.contains("Tài khoản cũ") })
        assertEquals(BuddyFinancialAssistant.Topic.PERSONAL, BuddyFinancialAssistant.classify(local.input))
        assertEquals(BuddyFinancialAssistant.Topic.UNCLEAR, BuddyFinancialAssistant.classify("Còn bao nhiêu?"))
    }

    private fun adapter(api: BuddyAssistantApi) = BuddyAssistantAdapter(true, { api }, { "test-session" })
}
