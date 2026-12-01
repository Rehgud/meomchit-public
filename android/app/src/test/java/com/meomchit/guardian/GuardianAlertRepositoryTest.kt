package com.meomchit.guardian

import com.meomchit.history.AlertStatus
import com.meomchit.history.GuardianAlertDao
import com.meomchit.history.GuardianAlertEntity
import com.meomchit.network.api.CoreApi
import com.meomchit.network.dto.BlockRequest
import com.meomchit.network.dto.EventItem
import com.meomchit.network.dto.EventListResponse
import com.meomchit.network.dto.OkResponse
import com.meomchit.network.dto.PolicyResponse
import com.meomchit.network.fake.FakeCoreApi
import com.meomchit.policy.PolicyCache
import com.meomchit.push.PushMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [차단하기] 성공 판정을 서버1의 실제 저장 방식에 맞춰 잠근다(2026-09-14 재검증 A2).
 *
 * 서버1은 보낸 호스트를 등록도메인으로 줄여 저장한다 — `login.kbstarr-security.tk` → `kbstarr-security.tk`.
 * 문자열 equals 로 판정하던 때는 서버에 저장됐는데도 보호자 화면에 "차단하지 못했어요"가 떴다.
 */
class GuardianAlertRepositoryTest {

    /** 서버1 흉내 — 등록도메인 정규화는 이 테스트에 필요한 만큼만(마지막 두 라벨). */
    private class ServerOne(private val stores: Boolean = true) : CoreApi by FakeCoreApi(latencyMs = 0) {
        private val stored = mutableSetOf<String>()

        override suspend fun guardianBlock(body: BlockRequest): OkResponse {
            if (stores) body.domain?.let { stored += it.split('.').takeLast(2).joinToString(".") }
            return OkResponse(true)
        }

        override suspend fun getPolicy(childId: String) = PolicyResponse(
            childId = childId,
            blockedDomains = stored.toList(),
            blockedSenders = emptyList(),
            whitelistDomains = emptyList(),
            strictMode = false,
            alwaysCheckServer = false,
            updatedAt = null,
        )
    }

    private class StatusDao : GuardianAlertDao {
        val status = mutableMapOf<String, String>()
        override fun observeRecent(limit: Int): Flow<List<GuardianAlertEntity>> = emptyFlow()
        override suspend fun byId(id: String): GuardianAlertEntity? = null
        override suspend fun insertIfAbsent(row: GuardianAlertEntity): Long = 1
        override suspend fun setStatus(id: String, status: String) { this.status[id] = status }
    }

    private fun alert(url: String) = GuardianAlertEntity(
        eventId = "e1", childId = "c1", url = url, sender = null, riskLevel = "DANGER",
        createdAt = 0, title = null, summary = null, analysisId = null,
    )

    private fun block(core: CoreApi, dao: StatusDao, url: String) =
        runBlocking { GuardianAlertRepository(dao, core, PolicyCache(), "g1").block(alert(url)) }

    @Test fun `하위 도메인 링크 - 서버가 등록도메인으로 줄여 저장해도 차단 성공`() {
        val dao = StatusDao()
        assertTrue(block(ServerOne(), dao, "http://login.kbstarr-security.tk/verify"))
        assertEquals(AlertStatus.BLOCKED, dao.status["e1"])
    }

    @Test fun `시연 대본 도메인은 그대로 성공`() {
        assertTrue(block(ServerOne(), StatusDao(), "http://kbstarr-security.tk/login"))
    }

    @Test fun `200 을 줘도 정책에 들어가지 않았으면 실패`() {
        val dao = StatusDao()
        assertFalse(block(ServerOne(stores = false), dao, "http://kbstarr-security.tk/login"))
        assertNull(dao.status["e1"])
    }

    // ── 링크 없는 위험 문자(MESSAGE_SMISHING) — 전에는 푸시는 Unknown 으로, 목록은 url 이 없어서 버렸다 ──

    @Test fun `MESSAGE_SMISHING 푸시는 url 없이도 위험 알림이 된다`() {
        val m = PushMessage.parse(mapOf("type" to "MESSAGE_SMISHING", "childId" to "c1", "riskLevel" to "DANGER", "eventId" to "e9"))
        assertTrue(m is PushMessage.DangerDetected)
        assertEquals("", (m as PushMessage.DangerDetected).url)
        // DANGER_DETECTED 는 여전히 url 이 있어야 한다.
        assertTrue(PushMessage.parse(mapOf("type" to "DANGER_DETECTED", "childId" to "c1")) is PushMessage.Unknown)
    }

    @Test fun `목록 동기화는 url 없는 이벤트도 넣고, 막을 링크가 없으니 차단은 하지 않는다`() = runBlocking {
        val inserted = mutableListOf<GuardianAlertEntity>()
        val dao = object : GuardianAlertDao by StatusDao() {
            override suspend fun insertIfAbsent(row: GuardianAlertEntity): Long { inserted += row; return 1 }
        }
        val core = object : CoreApi by FakeCoreApi(latencyMs = 0) {
            override suspend fun listEvents(childId: String, limit: Int) =
                EventListResponse(listOf(EventItem(eventId = "e9", childId = childId, url = null)))
        }
        val repo = GuardianAlertRepository(dao, core, PolicyCache(), "g1")
        repo.refresh("c1")
        assertEquals("", inserted.single().url)
        assertFalse(repo.block(inserted.single()))
    }
}
