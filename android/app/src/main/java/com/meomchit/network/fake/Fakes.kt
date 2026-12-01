package com.meomchit.network.fake

import com.meomchit.analysis.OnDeviceHeuristic
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.network.api.AnalysisApi
import com.meomchit.network.api.CoreApi
import com.meomchit.network.dto.*
import kotlinx.coroutines.delay

/**
 * mock 구현. ②~⑦단계의 기본값이고, ⑧ 통합에서 실서버로 교체된다.
 *
 * 교체는 `NetworkModule` 이 `BuildConfig.USE_FAKE_API` 를 보고 고르는 한 줄이다 —
 * 호출부(화면·리포지토리)는 인터페이스만 알기 때문에 손대지 않는다.
 *
 * **Fake 는 성공만 돌려주지 않는다.** 서버가 느릴 때와 죽었을 때가 시연에서 실제로
 * 일어나므로(시연 서버 = 팀장 노트북 + 폰 핫스팟, FEASIBILITY 4절) 지연을 넣고,
 * 실패를 재현할 수 있게 스위치를 둔다. 성공만 흉내 내는 mock 은 통합에서 반드시 터진다.
 */
/**
 * 개발용 "서버 끊기" 스위치. 켜 두면 두 fake 가 모든 호출에 실패한다 — 핫스팟이 끊긴 시연을
 * 재현해 온디바이스 판정·"이 휴대폰에서만 확인"·재검사(④(b))를 눈으로 본다.
 * `failNext` 가 한 번짜리라면 이건 스위치다. 제품 코드는 이 객체를 모른다(DevBar 에서만 만진다).
 */
object FakeSwitch {
    @Volatile var offline: Boolean = false
}

class FakeAnalysisApi(
    private val latencyMs: Long = 400,
    @Volatile var failNext: Boolean = false,
) : AnalysisApi {

    override suspend fun gsbCheck(body: GsbCheckRequest): GsbCheckResponse {
        delay(latencyMs)
        maybeFail()
        val bad = KNOWN_BAD.any { body.url.contains(it) }
        return GsbCheckResponse(
            safe = !bad,
            riskLevel = if (bad) RiskLevel.DANGER else RiskLevel.SAFE,
            source = "FAKE",
            reason = if (bad) "알려진 악성 주소예요." else null,
            code = if (bad) "GSB_LISTED" else "NOT_LISTED",
        )
    }

    /** 실서버(계약 C4)처럼 앱이 보낸 analysisId 를 돌려준다. 고정값을 쓰면 FakeCoreApi 멱등이 다른 문자까지 한 건으로 합친다. */
    override suspend fun analyze(body: AnalyzeRequest): AnalyzeResponse =
        scripted(body).let { it.copy(analysisId = body.analysisId ?: it.analysisId) }

    private suspend fun scripted(body: AnalyzeRequest): AnalyzeResponse {
        delay(latencyMs)
        maybeFail()
        // ponytail: 링크 없는 문자는 mock 에서 늘 🟢. 본문 판정을 흉내 내야 하면 서버2 keyword_filter 를 옮긴다.
        if (body.url == null) return AnalyzeResponse(
            riskLevel = RiskLevel.SAFE, score = 0.0, title = "안전한 문자예요",
            summaryMessage = "특별한 문제를 찾지 못했어요.",
        )
        val bad = KNOWN_BAD.any { body.url.contains(it) }
        val shortened = SHORTENERS.any { body.url.contains(it) }
        return when {
            bad -> AnalyzeResponse(
                // 시연 대본의 두 도메인. 문장은 APP_WRITING(제목=판정 ~예요 · 요약=지시 · 근거=이유)을 따른다 —
                // 계약 예시(API_CONTRACT 1-2)의 "접속하지 않는 것을 권장합니다"는 앱 유일의 ~습니다 문장이었고
                // 알림("문자 속 링크를 열지 마세요.")에서 화면으로 넘어오는 순간 말투가 바뀌었다(2026-09-08).
                riskLevel = RiskLevel.DANGER,
                score = 0.87,
                title = "위험한 링크예요",
                summaryMessage = "이 링크를 열지 마세요.",
                detailReasons = listOf(
                    "만들어진 지 3일밖에 안 된 주소예요.",
                    "국민은행 공식 주소와 아주 비슷하게 흉내 냈어요.",
                    "비밀번호를 입력하게 하는 화면이 있어요.",
                ),
                redirectChain = listOf(body.url, "http://kbstarr-security.tk/login"),
                finalUrl = "http://kbstarr-security.tk/login",
                analysisId = "fake-danger-001",
            )
            shortened -> AnalyzeResponse(
                riskLevel = RiskLevel.WARNING,
                score = 0.52,
                title = "확인이 필요한 링크예요",
                summaryMessage = "열기 전에 한 번 더 확인해 주세요.",
                // QR 코드에는 보낸 번호가 없다 — 없는 번호를 근거로 들지 않는다.
                detailReasons = listOfNotNull(
                    "짧게 줄인 주소라 어디로 가는지 미리 알 수 없어요.",
                    "보낸 번호가 저장되지 않은 번호예요.".takeIf { body.context?.sender != null },
                ),
                // 단축 URL 은 정의상 리디렉션이 있다. 홉 하나만 돌려주면 S4 의
                // "이 주소들을 거쳐 갔어요"가 mock 에서는 영영 안 뜨고, 실서버를 붙이는
                // ⑧에서 처음 렌더된다 — 그때 처음 보는 화면이 되면 안 된다.
                redirectChain = listOf(body.url, "http://event-promo.example.com/landing?id=8f3a"),
                finalUrl = "http://event-promo.example.com/landing?id=8f3a",
                analysisId = "fake-warn-001",
            )
            // 대본 밖 URL 은 하드코딩이 아니라 **서버와 같은 종류의 규칙**으로 판정한다.
            //
            // 처음엔 여기도 "그 외는 전부 SAFE" 였는데, 그러면 `kbstarr-login.xyz` 처럼
            // 대본에 없는 사칭 주소가 mock 에서 초록으로 나온다. 실서버(`url_pattern.py`)는
            // 같은 주소를 위험으로 잡으므로 **mock 에서만 통과하는 가짜 초록**이 되고,
            // 그건 ⑧ 통합에서야 드러난다. Fake 는 성공만 흉내 내지 않는다(클래스 주석).
            else -> heuristicResponse(body.url)
        }
    }

    /** 온디바이스 휴리스틱을 서버 응답 모양으로 감싼다. 규칙 자체는 `url_pattern.py` 계열이다. */
    private fun heuristicResponse(url: String): AnalyzeResponse {
        val h = OnDeviceHeuristic.judge(url, smsBody = null)
        return when (h.riskLevel) {
            RiskLevel.DANGER -> AnalyzeResponse(
                riskLevel = RiskLevel.DANGER, score = maxOf(h.score, 0.7),
                title = "위험한 링크예요",
                summaryMessage = "이 링크를 열지 마세요.",
                detailReasons = h.reasons,
                redirectChain = listOf(url), finalUrl = url, analysisId = "fake-heuristic-danger",
            )
            RiskLevel.WARNING -> AnalyzeResponse(
                riskLevel = RiskLevel.WARNING, score = maxOf(h.score, 0.4),
                title = "확인이 필요한 링크예요",
                summaryMessage = "열기 전에 한 번 더 확인해 주세요.",
                detailReasons = h.reasons,
                redirectChain = listOf(url), finalUrl = url, analysisId = "fake-heuristic-warn",
            )
            RiskLevel.SAFE -> AnalyzeResponse(
                riskLevel = RiskLevel.SAFE, score = 0.08,
                title = "안전한 링크예요",
                summaryMessage = "특별한 문제를 찾지 못했어요.",
                detailReasons = listOf("오래전부터 쓰이는 주소예요."),
                redirectChain = listOf(url), finalUrl = url, analysisId = "fake-safe-001",
            )
        }
    }

    private fun maybeFail() {
        if (FakeSwitch.offline) throw java.io.IOException("FakeAnalysisApi: 서버 끊김(개발용 스위치)")
        if (failNext) {
            failNext = false
            throw java.io.IOException("FakeAnalysisApi: 강제 실패 (서버 없음 상태 재현)")
        }
    }

    private companion object {
        val KNOWN_BAD = listOf("kbstarr-security.tk", "fakebank-login.com")
        val SHORTENERS = listOf("bit.ly", "tinyurl.com", "buly.kr")
    }
}

class FakeCoreApi(
    private val latencyMs: Long = 250,
    @Volatile var failNext: Boolean = false,
) : CoreApi {

    /** 보호자가 [guardianBlock] 으로 차단한 것이 [getPolicy] 에 반영된다 — 머니샷의 배관. */
    private val blockedDomains = mutableSetOf("kbstarr-security.tk", "fakebank-login.com")
    private val blockedSenders = mutableSetOf<String>()
    private val whitelist = mutableSetOf("naver.com", "kbstar.com", "daum.net", "google.com")
    private val events = mutableListOf(
        EventItem(
            eventId = "e1",
            childId = DEMO_CHILD,
            url = "http://kbstarr-security.tk/login",
            sender = "010-1234-5678",
            riskLevel = RiskLevel.DANGER,
            // 시연 스크린샷에 "9월 2일"이 뜨지 않게 지금 시각으로(조사 함정 12).
            createdAt = java.time.Instant.now().minusSeconds(600).toString(),
            status = "OPEN",
            title = "위험한 링크예요",
            summaryMessage = "이 링크를 열지 마세요.",
            detailReasons = listOf(
                "만들어진 지 3일밖에 안 된 주소예요.",
                "국민은행 공식 주소와 아주 비슷하게 흉내 냈어요.",
                "비밀번호를 입력하게 하는 화면이 있어요.",
            ),
            analysisId = "fake-danger-001",
        )
    )
    @Volatile private var policyUpdatedAt: String = java.time.Instant.now().toString()

    /**
     * 개발용 — 자녀 휴대폰에 POLICY_UPDATE 를 흉내 낼 때, 이 프로세스의 fake 에도 같은 목록을 심는다.
     * 안 하면 푸시로 적용한 도메인을 곧이어 도는 sync(getPolicy)가 자기 fake 목록으로 덮어 지운다.
     * 제품 코드는 이걸 부르지 않는다(dev/ 만).
     */
    fun devSeedBlocked(domains: Collection<String>) {
        blockedDomains += domains.map { it.lowercase() }
        policyUpdatedAt = java.time.Instant.now().toString()
    }

    override suspend fun registerFcmToken(body: FcmTokenRequest): OkResponse {
        delay(latencyMs); maybeFail(); return OkResponse(true)
    }

    override suspend fun getPolicy(childId: String): PolicyResponse {
        delay(latencyMs); maybeFail()
        return PolicyResponse(
            childId = childId,
            blockedDomains = blockedDomains.toList(),
            blockedSenders = blockedSenders.toList(),
            whitelistDomains = whitelist.toList(),
            strictMode = false,
            alwaysCheckServer = false,
            updatedAt = policyUpdatedAt,
        )
    }

    override suspend fun reportEvent(body: EventRequest): EventResponse {
        delay(latencyMs); maybeFail()
        // 멱등: 같은 analysisId 가 두 번 오면 기존 eventId 를 그대로 돌려준다 (API_CONTRACT 8-1).
        val existing = body.analysisId?.let { id -> events.firstOrNull { it.eventId == "a-$id" } }
        if (existing != null) return EventResponse(true, 1, existing.eventId)
        val id = "a-${body.analysisId ?: events.size + 1}"
        events.add(
            0,
            EventItem(
                eventId = id, childId = body.childId, url = body.url, sender = body.sender,
                riskLevel = body.riskLevel, createdAt = java.time.Instant.now().toString(), status = "OPEN",
                analysisId = body.analysisId, source = body.source,
            )
        )
        return EventResponse(ok = true, notifiedGuardians = 1, eventId = id)
    }

    override suspend fun listEvents(childId: String, limit: Int): EventListResponse {
        delay(latencyMs); maybeFail()
        return EventListResponse(events.filter { it.childId == childId }.take(limit))
    }

    override suspend fun guardianBlock(body: BlockRequest): OkResponse {
        delay(latencyMs); maybeFail()
        body.domain?.let { blockedDomains += it.lowercase() }
        body.sender?.let { blockedSenders += it }
        policyUpdatedAt = java.time.Instant.now().toString()
        return OkResponse(true)
    }

    private fun maybeFail() {
        if (FakeSwitch.offline) throw java.io.IOException("FakeCoreApi: 서버 끊김(개발용 스위치)")
        if (failNext) {
            failNext = false
            throw java.io.IOException("FakeCoreApi: 강제 실패 (서버 없음 상태 재현)")
        }
    }

    companion object {
        const val DEMO_CHILD = "device-uuid-1234"
    }
}
