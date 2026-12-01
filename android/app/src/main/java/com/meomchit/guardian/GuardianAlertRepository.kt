package com.meomchit.guardian

import android.util.Log
import com.meomchit.analysis.OnDeviceHeuristic
import com.meomchit.analysis.model.LocalVerdict
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.history.AlertStatus
import com.meomchit.history.GuardianAlertDao
import com.meomchit.history.GuardianAlertEntity
import com.meomchit.network.api.CoreApi
import com.meomchit.network.dto.BlockRequest
import com.meomchit.network.dto.EventItem
import com.meomchit.policy.PolicyCache
import com.meomchit.push.PushMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

/**
 * 보호자 휴대폰의 알림 저장소 — 푸시 수신 ∪ 서버 목록, 로컬 상태(차단됨·괜찮음).
 *
 * ## [차단하기]의 성공 판정은 200 이 아니라 "자녀 휴대폰에서 실제로 막히는가"다
 *
 * 200 만 믿고 "차단했어요"를 띄우면, 서버가 저장하지 않았을 때 시연에서 자녀 휴대폰은 여전히 열린다.
 * 그래서 차단 뒤 `GET /v1/policy` 를 다시 읽어 캐시에 넣고, 자녀가 링크 탭에서 쓰는 판정([PolicyCache.judge])으로
 * 그 호스트가 막힐 때만 성공이다. 보낸 문자열과 같은지(equals)로 보면 안 된다 — 서버1은 등록도메인으로
 * 줄여 저장해서(`login.kbstarr-security.tk` → `kbstarr-security.tk`) 저장됐는데도 실패로 떴다(2026-09-14 재검증 A2).
 * 하위도메인도 막히지만, 다른 호스팅 테넌트나 화이트리스트로 허용된 주소는 차단 성공으로 표시하지 않는다
 * (`blockAndConfirmPolicy` · GuardianBlockPolicyTest).
 *
 * 보내는 도메인은 이벤트 url 의 **호스트 그대로**(www 만 뗀다). 등록도메인을 앱이 추측하지 않는다 —
 * `co.kr` 이 나가면 자녀 휴대폰의 `.co.kr` 전체가 막힌다(PolicyCache 가 방어하는 그 버그를 보내는 쪽에서 만들지 않는다).
 */
class GuardianAlertRepository(
    private val dao: GuardianAlertDao,
    private val coreApi: CoreApi,
    private val policyCache: PolicyCache,
    private val guardianId: String,
) {

    @Volatile
    var lastSyncOk: Boolean? = null
        private set

    fun observeRecent(limit: Int = 50): Flow<List<GuardianAlertEntity>> = dao.observeRecent(limit)

    /**
     * 푸시로 받은 한 건을 저장한다. 이미 있으면(같은 eventId — FCM 중복 배달, 또는 목록 동기화가 먼저 넣음)
     * null — 호출부가 두 번 울리지 않게 한다(서버1 FCM_REGISTRATION 5절 6).
     */
    suspend fun receive(msg: PushMessage.DangerDetected): GuardianAlertEntity? {
        val now = System.currentTimeMillis()
        val id = msg.eventId ?: "local-${(msg.url + "@" + (now / 60_000)).hashCode()}"
        val row = GuardianAlertEntity(
            eventId = id, childId = msg.childId, url = msg.url, sender = msg.sender,
            riskLevel = msg.riskLevel.name, createdAt = now,
            title = msg.title, summary = msg.summary, reasons = msg.reasons, analysisId = msg.analysisId,
            source = msg.source,
        )
        return if (dao.insertIfAbsent(row) != -1L) row else null
    }

    /**
     * 서버 목록을 끌어와 없는 건만 넣는다. 로컬 status 는 건드리지 않는다.
     * 실패해도 저장된 목록은 그대로다 — 홈이 "새 알림을 받아오지 못했어요"라고만 말한다.
     */
    suspend fun refresh(childId: String) {
        val r = runCatching { withTimeoutOrNull(REFRESH_BUDGET_MS) { coreApi.listEvents(childId) } }
            .onFailure { Log.w(TAG, "알림 목록 실패 — 저장된 것만 보여준다: ${it.message}") }
            .getOrNull()
        if (r == null) { lastSyncOk = false; return }
        var added = 0
        for (e in r.events) {
            val row = e.toEntity() ?: continue
            if (dao.insertIfAbsent(row) != -1L) added++
        }
        lastSyncOk = true
        Log.i(TAG, "알림 목록 동기화 — 서버 ${r.events.size}건, 새로 ${added}건")
    }

    /** @return 정책에 실제로 반영됐으면 true. */
    suspend fun block(alert: GuardianAlertEntity): Boolean {
        val domain = OnDeviceHeuristic.hostOf(alert.url) ?: return false
        val ok = runCatching {
            withTimeoutOrNull(BLOCK_BUDGET_MS) {
                blockAndConfirmPolicy(
                    coreApi,
                    policyCache,
                    BlockRequest(
                        guardianId = guardianId, childId = alert.childId,
                        domain = domain, sender = alert.sender, action = "BLOCK_DOMAIN",
                    )
                )
            } ?: false
        }.onFailure { Log.w(TAG, "차단 실패: ${it.message}") }.getOrDefault(false)
        if (ok) dao.setStatus(alert.eventId, AlertStatus.BLOCKED)
        Log.i(TAG, "차단 ${if (ok) "성공" else "실패"} domain=$domain eventId=${alert.eventId}")
        return ok
    }

    /** [괜찮아요] — 로컬 표시만. 서버에 기록할 엔드포인트가 계약에 없다(API_CONTRACT 10절 제안). */
    suspend fun close(alert: GuardianAlertEntity) {
        dao.setStatus(alert.eventId, AlertStatus.CLOSED)
    }

    suspend fun byId(id: String): GuardianAlertEntity? = dao.byId(id)

    /** 이미 차단된 도메인인가 — 정책 캐시 기준(다른 이벤트로 차단했어도 이 행은 막힌 상태다). */
    fun isBlockedByPolicy(alert: GuardianAlertEntity): Boolean =
        policyCache.judge(OnDeviceHeuristic.hostOf(alert.url)) is LocalVerdict.Blocked

    private fun EventItem.toEntity(): GuardianAlertEntity? {
        val created = runCatching { Instant.parse(createdAt).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        return GuardianAlertEntity(
            // url 없음 = 링크 없는 위험 문자(MESSAGE_SMISHING). 열은 NOT NULL 그대로 두고 "" 로 넣는다(스키마를 바꾸면 이력이 지워진다).
            eventId = eventId, childId = childId ?: "", url = url.orEmpty(), sender = sender,
            riskLevel = (riskLevel ?: RiskLevel.DANGER).name, createdAt = created,
            title = title, summary = summaryMessage, reasons = detailReasons, analysisId = analysisId,
            status = if (status == "CLOSED") AlertStatus.CLOSED else AlertStatus.OPEN,
            source = source,
        )
    }

    private companion object {
        const val TAG = "MeomchitPush"
        const val REFRESH_BUDGET_MS = 5_000L
        const val BLOCK_BUDGET_MS = 8_000L
    }
}

/** Re-read the authoritative policy before confirming a domain block. */
internal suspend fun blockAndConfirmPolicy(
    coreApi: CoreApi,
    cache: PolicyCache,
    request: BlockRequest,
): Boolean {
    val domain = requireNotNull(request.domain)
    coreApi.guardianBlock(request)
    val policy = coreApi.getPolicy(request.childId)
    // Update only after GET succeeds; an outage must preserve the previous cache.
    cache.replace(
        blocked = policy.blockedDomains.toSet(),
        whitelist = policy.whitelistDomains.toSet(),
        blockedAt = policy.updatedAt ?: Instant.now().toString(),
        guardian = cache.guardianName,
    )
    return cache.judge(domain) is LocalVerdict.Blocked
}
