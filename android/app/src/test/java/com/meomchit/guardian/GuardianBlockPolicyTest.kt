package com.meomchit.guardian

import com.meomchit.network.api.CoreApi
import com.meomchit.network.dto.*
import com.meomchit.policy.PolicyCache
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class GuardianBlockPolicyTest {
    @Test fun registeredDomainRuleConfirmsTheRequestedSubdomain() = runBlocking {
        val api = PolicyApi(PolicyResponse("child", blockedDomains = listOf("example.co.kr")))
        val cache = PolicyCache()

        assertTrue(blockAndConfirmPolicy(api, cache, request("login.example.co.kr")))
        assertEquals(listOf("POST:login.example.co.kr", "GET:child"), api.calls)
        assertEquals(setOf("example.co.kr"), cache.blocked)
    }

    @Test fun hostedSiteRuleAppliesOnlyToThatTenantAndItsSubdomains() = runBlocking {
        val api = PolicyApi(PolicyResponse("child", blockedDomains = listOf("bad.github.io")))
        val cache = PolicyCache()

        assertTrue(blockAndConfirmPolicy(api, cache, request("sub.bad.github.io")))
        assertFalse(blockAndConfirmPolicy(api, cache, request("good.github.io")))
        assertFalse(blockAndConfirmPolicy(api, cache, request("bad.github.io.evil.example")))
        assertFalse(blockAndConfirmPolicy(api, cache, request("notbad.github.io")))
    }

    @Test fun whitelistPrecedencePreventsAFalseSuccess() = runBlocking {
        val api = PolicyApi(
            PolicyResponse(
                "child",
                blockedDomains = listOf("example.com"),
                whitelistDomains = listOf("trusted.example.com"),
            )
        )
        assertFalse(blockAndConfirmPolicy(api, PolicyCache(), request("trusted.example.com")))
    }

    @Test fun successfulPostWithoutAStoredRuleIsNotSuccess() = runBlocking {
        val cache = seededCache()
        val api = PolicyApi(PolicyResponse("child"))

        assertFalse(blockAndConfirmPolicy(api, cache, request("previous.example")))
        assertTrue(cache.blocked.isEmpty())
    }

    @Test fun failedPolicyReadDoesNotConfirmOrEraseThePreviousCache() = runBlocking {
        val cache = seededCache()
        val api = PolicyApi(PolicyResponse("child"), failRead = true)

        try {
            blockAndConfirmPolicy(api, cache, request("new.example"))
            fail("A failed policy read must not confirm the block")
        } catch (_: IOException) {
            // GuardianAlertRepository.block converts this failure to false.
        }
        assertEquals(listOf("POST:new.example", "GET:child"), api.calls)
        assertEquals(setOf("previous.example"), cache.blocked)
        assertEquals(setOf("trusted.example"), cache.whitelist)
        assertEquals("2026-09-09T00:00:00Z", cache.blockedAtIso)
    }

    private fun seededCache() = PolicyCache().apply {
        replace(
            blocked = setOf("previous.example"),
            whitelist = setOf("trusted.example"),
            blockedAt = "2026-09-09T00:00:00Z",
            guardian = "guardian",
        )
    }

    private fun request(domain: String) =
        BlockRequest(guardianId = "guardian", childId = "child", domain = domain)

    private class PolicyApi(
        private val policy: PolicyResponse,
        private val failRead: Boolean = false,
    ) : CoreApi {
        val calls = mutableListOf<String>()

        override suspend fun guardianBlock(body: BlockRequest): OkResponse {
            calls += "POST:${body.domain}"
            return OkResponse()
        }

        override suspend fun getPolicy(childId: String): PolicyResponse {
            calls += "GET:$childId"
            if (failRead) throw IOException("simulated policy read failure")
            return policy
        }

        override suspend fun registerFcmToken(body: FcmTokenRequest): OkResponse = error("unused")
        override suspend fun reportEvent(body: EventRequest): EventResponse = error("unused")
        override suspend fun listEvents(childId: String, limit: Int): EventListResponse = error("unused")
    }
}
