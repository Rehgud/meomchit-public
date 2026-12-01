package com.meomchit.analysis

import android.util.Log
import com.meomchit.analysis.model.LocalVerdict
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.history.ORIGIN_QR
import com.meomchit.history.ScanDao
import com.meomchit.history.ScanEntity
import com.meomchit.network.api.AnalysisApi
import com.meomchit.network.api.CoreApi
import com.meomchit.network.dto.EventRequest
import com.meomchit.network.dto.AnalyzeContext
import com.meomchit.network.dto.AnalyzeRequest
import com.meomchit.network.dto.GsbCheckRequest
import com.meomchit.notify.ScanNotifier
import com.meomchit.policy.PolicyCache
import com.meomchit.sms.SmsUrlExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer

/** 이 판정을 실제로 내린 것이 무엇인가. 통합(⑧) 때 "어디가 안 붙었나"를 로그에서 바로 본다. */
enum class ScanSource {
    /** 보호자가 차단한 도메인 — 로컬 정책 캐시. 서버를 타지 않는다. */
    LOCAL_BLOCK,

    /** `POST /v1/gsb-check` 가 악성이라고 답했다. */
    GSB,

    /** `POST /v1/analyze` 응답. 정상 경로. */
    SERVER,

    /** 서버에 못 닿아 온디바이스 휴리스틱만으로 낸 판정. */
    ON_DEVICE,

    /**
     * `POST /v1/analyze` 가 답은 했지만 격리 분석 환경이 없어 "분석 보류" 🟡을 줬다(`analysisPending`).
     * 서버에 닿았으니 "이 휴대폰에서만 확인"은 아니다. 그래도 확인이 끝난 판정이 아니라 ON_DEVICE 와 같이 재검사한다.
     */
    SERVER_PENDING,
}

/**
 * ③단계 — 문자 한 통이 들어와서 판정·기록·알림까지 가는 전체 경로.
 *
 * `SmsReceiver` 와 분리한 이유는 두 가지다.
 * 1. 리시버는 테스트할 수 없지만 이 클래스는 개발용 [주입][com.meomchit.dev.SmsInjector] 으로 그대로 돌려볼 수 있다.
 * 2. ⑤단계에서 카카오톡 `NotificationListenerService` 가 붙을 때 입구만 하나 더 생기고
 *    판정 경로는 이 파일 하나로 남는다.
 *
 * ## 판정 순서
 *
 * ```
 * 0. 본문 NFKC 정규화  (아래 "왜 정규화하나")
 * 1. 로컬 차단목록     → DANGER 확정. 서버 안 감. 보호자가 이미 내린 결정이다
 * 2. gsb-check        → safe=false 면 DANGER. **safe=true 는 믿지 않는다** (아래)
 * 3. analyze          → 최종 판정. 신호등 화면(S3)이 쓸 필드가 여기서 온다
 * 4. (2·3 실패)       → 온디바이스 휴리스틱. 서버 없음 상태의 안전망
 * ```
 *
 * ### 화이트리스트로 서버 호출을 건너뛰지 않는다 (문자 경로에 한해)
 *
 * APP_UX_SPEC 5절은 "로컬 화이트리스트 히트면 서버를 타지 않는다"고 적었는데, 그건
 * **순간 B(링크 탭)** 의 규칙이다. 거기서는 사용자가 기다리고 있어서 왕복 한 번이
 * 화면 깜빡임으로 보인다. **순간 A(문자 도착)** 에는 기다리는 사람이 없다.
 *
 * 그리고 데이터가 반대라고 말한다. 팀 코퍼스의 스미싱 170건에서 가장 많이 쓰인 도메인이
 * `t.me`(12) · **`naver.com`(12)** · `kakao.com`(7) · `band.us`(7) 다 —
 * 정상 도메인 위에 올린 피싱·유인 페이지다. 우리 화이트리스트 씨앗값에 `naver.com`·
 * `daum.net` 이 들어 있으므로, 히트 시 서버를 건너뛰면 **그 19건을 검사도 없이
 * 안전하다고 표시**하게 된다.
 *
 * 그래서 문자 경로에서 화이트리스트는 "서버를 건너뛸 이유"가 아니라
 * **"서버가 죽었을 때 온디바이스가 헛짚지 않게 하는 억제기"** 로만 쓴다.
 * 링크 탭 경로(`LinkGuardActivity`)의 즉시 통과는 그대로다.
 *
 * ### `gsb-check` 의 `safe: true` 를 근거로 안전을 표시하지 않는다
 *
 * 실서버의 `/v1/gsb-check` 는 **어떤 URL 을 넣어도 `safe: true`** 를 돌려주는 스텁이다
 * (API_CONTRACT 9절 실측). 이걸 그대로 믿으면 앱은 모든 링크를 안전하다고 표시한다 —
 * 200 이 오고 파싱도 되므로 **테스트에서 안 걸리고 시연에서 터지는** 종류의 실패다.
 * 그래서 이 파이프라인은 gsb 의 **위험 신호만** 받아들이고 안전 신호는 버린다.
 * 가언이 실제 GSB 를 붙이면 이 주석과 [trustGsbSafe] 를 같이 지운다.
 *
 * ### 왜 NFKC 정규화를 하나
 *
 * 코퍼스 본문의 13.3%(756/5,685)가 NFKC 로 바뀐다. 실존하는 난독화가
 * `ⓘⓈ.gd` · `79ⓑⓔⓣ-a.com` · `v𝘷𝘥.im` 같은 형태인데, 브라우저는 이걸 정상 도메인으로
 * 열어주고 우리 정규식·차단목록은 영원히 안 맞는다. 반대로 전각 콜론(`등록하세요：w.l3v.cc`)은
 * 정규화 없이는 콜론까지 호스트로 빨아들여 서버에 쓰레기 URL 을 보낸다.
 *
 * 정규화한 본문을 **저장·표시에도 그대로 쓴다.** 원문과 정규화본을 둘 다 들고 다니면
 * 어느 쪽으로 판정했는지가 갈리고, 그건 오늘 이 파일에서 이미 두 번 났던 종류의 버그다
 * (URL 지우는 규칙이 둘, 호스트 소문자화가 둘). 고령 사용자에게는 원문자보다
 * 정규화된 글자가 읽기도 낫다.
 */
class ScanPipeline(
    private val analysisApi: AnalysisApi,
    private val coreApi: CoreApi,
    private val policyCache: PolicyCache,
    private val dao: ScanDao,
    private val notifier: ScanNotifier,
    private val childId: String,
    /** 이벤트 보고를 던질 스코프 — 리시버 예산 밖에서 따로 돈다. */
    private val reportScope: CoroutineScope,
    /** 앱의 `POST /v1/events` 폴백 보고 전체 스위치. 서버2가 `QUEUED` 로 맡은 판정은 켜 둬도 보내지 않는다. */
    private val reportEvents: Boolean = true,
    /**
     * 문자 한 통의 링크들이 서버를 기다릴 수 있는 시간. 링크는 차례로 검사하고 링크마다 [serverBudgetMs] 까지
     * 기다리는데, 전에는 리시버가 8초에 문자 처리 전체를 끊었고 그러면 그때까지의 판정이 저장도 알림도 없이
     * 사라졌다. 느린 서버에서는 링크 둘이 분석 보류만 받아도 8.6초다(2026-10-11 실측: 사전 조회 0.6초 +
     * 보류 응답 3.7초). 그 8초를 여기로 옮겼다: 8초 안에 끝나던 문자는 전과 똑같이 검사하고, 넘기는 문자는
     * 남은 링크만 서버 없이 판정한 뒤 저장·알림까지 간다(리시버의 한도는 그 뒤인 9.5초다).
     */
    private val messageBudgetMs: Long = 8_000L,
) {

    /**
     * 서버 왕복 예산.
     *
     * 리시버의 `goAsync()` 한도는 **10초**다 — 60초가 아니다. `InboundSmsHandler` 가
     * SMS_RECEIVED 에 `FLAG_RECEIVER_FOREGROUND` 를 붙여서 포그라운드 브로드캐스트
     * 상수(BROADCAST_FG_TIMEOUT)가 적용되고, 넘기면 진짜 ANR 이 뜬다.
     * 게다가 디버거가 붙어 있으면 ANR 이 억제되므로 **개발 중엔 멀쩡하고 시연장에서만 터진다.**
     *
     * `NetworkModule` 의 analysisApi 는 connect 5초 + read 15초라 최악 20초까지 늘어질 수
     * 있어서, 여기서 잘라 준다. 5초를 넘기면 온디바이스로 내려가고 화면이 그렇게 말한다 —
     * 서버 예산은 원래 1~3초다(METADATA_SCOPE 5절).
     */
    private val serverBudgetMs = 5_000L

    /** 이벤트 보고 예산. 알림과 무관하게 뒤에서 돌지만, SMS 의 20초 임시 전력 창 안에서 끝나야 한다. */
    private val REPORT_BUDGET_MS = 3_000L

    /**
     * QR 코드 링크 하나의 서버 예산([checkLink]). 문자보다 길다 — 리시버의 10초 한도가 없고 사용자가 결과를 기다린다.
     * 처음 보는 주소는 서버2가 격리 브라우저로 열어 보는 데 4초까지 쓰고(ANALYSIS_MAX_SECONDS) 그 앞에 gsb-check 가 1~2초다.
     * 5초로는 끊겼다(2026-10-25 배포 서버 실측: gsb 1.5초 + analyze 3.3초째에 끊겨 "이 휴대폰에서만 확인"으로 떨어졌다).
     */
    private val QR_BUDGET_MS = 8_000L

    /** ⚠️ 실서버 gsb-check 가 스텁인 동안 false. 가언이 실제 GSB 를 붙이면 true 로 올린다. */
    private val trustGsbSafe = false

    data class Outcome(
        /** 판정한 링크. null 이면 링크 없는 문자 — 본문만으로 판정했다(서버2 `url` 생략, 이벤트는 MESSAGE_SMISHING). */
        val url: String?,
        val host: String?,
        val riskLevel: RiskLevel,
        val title: String,
        val summary: String,
        /** 자르지 않은 전체. 화면이 몇 줄 보여줄지는 화면이 정한다. */
        val reasons: List<String>,
        val source: ScanSource,
        val score: Double?,
        /** 이 링크의 멱등키. 서버 판정이면 서버가 돌려준 값(= 앱이 보낸 값), 아니면 앱이 [scanOne] 에서 만든 값. */
        val analysisId: String,
        val redirectChain: List<String> = emptyList(),
        val finalUrl: String? = null,
        /** 서버2가 이벤트 보고를 대기열에 넣었다 — 앱이 또 보내면 앱 timeout 건과 합쳐지지 않는 중복이 생긴다(P0-3). */
        val reportedByServer: Boolean = false,
    ) {
        val serverConfirmed: Boolean get() = source == ScanSource.SERVER || source == ScanSource.GSB
    }

    /**
     * 문자 한 통. 링크가 없으면 **본문만** 서버2에 묻는다(`url` 생략 — API_CONTRACT v0.6, 서버2 a08f460).
     * 팀 코퍼스 스미싱 170건 중 65건이 링크가 없다(전화를 걸게 만드는 부류). 그 판정은 서버2 문자 모델 몫이다 —
     * 2026-10-15 평가셋 측정에서 링크 없는 스미싱 35건 중 카드 승인 사칭 3건은 어느 모델도 잡지 못했다.
     * 링크 없는 문자에는 온디바이스 판정이 없다 — [OnDeviceHeuristic] 은 본문만으로 점수를 내지 않는다(오탐 67건).
     * 서버에 못 닿으면 "이 휴대폰에서만 확인" 🟢 으로 남기고 재검사가 다시 묻는다.
     *
     * @param budgetMs 이 문자가 서버를 기다릴 수 있는 시간. [messageBudgetMs] 보다 길게 줘도 그만큼만 쓴다 —
     *   줄이기만 된다. 장문 문자는 보관함에 본문이 들어오기를 기다린 만큼 줄여서 부른다([com.meomchit.sms.MmsInbox]).
     * @return 저장된 이력 행의 id. 본문이 비어 있으면 null.
     */
    suspend fun onMessage(sender: String?, rawBody: String, receivedAt: Long, budgetMs: Long = messageBudgetMs): Long? {
        val body = Normalizer.normalize(rawBody, Normalizer.Form.NFKC)
        val urls = SmsUrlExtractor.extract(body)
        Log.i(TAG, "SMS 수신 발신=${maskSender(sender)} 길이=${body.length} 링크=${urls.size}건")
        // 서버2는 url 도 본문도 없으면 422 다.
        if (body.isBlank()) return null
        // 링크가 없으면 url=null 한 건 — 본문만으로 묻는다.
        val targets: List<String?> = urls.ifEmpty { listOf(null) }

        // 링크가 여러 개면 **가장 위험한 것**이 그 문자의 판정이다.
        // 서버를 기다리는 시간은 문자 한 통에 [messageBudgetMs] 다. 앞 링크들이 다 쓰면 남은 링크는
        // 서버에 묻지 않고 온디바이스 판정으로 내려간다.
        val deadline = System.nanoTime() + minOf(budgetMs, messageBudgetMs) * 1_000_000
        val outcomes = targets.map { url ->
            // 올림한다. 버리면 뒤 링크가 예산보다 1ms 가까이 먼저 끊긴다.
            val left = (deadline - System.nanoTime() + 999_999) / 1_000_000
            scanOne(url, body, rawBody, sender, budgetMs = minOf(serverBudgetMs, left)).also { o ->
                Log.i(
                    TAG,
                    "  판정 ${o.riskLevel} <- ${o.source} host=${o.host} " +
                        "score=${o.score ?: "-"} 근거=${o.reasons.size}줄",
                )
                o.reasons.forEach { Log.i(TAG, "    · $it") }
            }
        }
        val mostSevere = outcomes.maxByOrNull { severity(it.riskLevel) } ?: return null
        // 이력은 문자 한 통에 한 줄이고 재검사는 그 줄의 링크 하나만 다시 묻는다. 전부 🟢 인데 서버가 확인하지
        // 못한 링크가 있으면 그 링크를 남긴다 — 확인된 🟢 을 남기면 이 문자는 "확인 끝"으로 세어지고, 확인 못 한
        // 링크는 아무도 다시 묻지 않는다. 🟡·🔴 이면 그대로다: 확인된 경고를 확인 안 된 것으로 바꿔 놓으면
        // 재검사가 그 줄을 🟢 으로 덮어쓸 수 있다.
        val decided = if (mostSevere.riskLevel == RiskLevel.SAFE) {
            outcomes.firstOrNull { !it.serverConfirmed } ?: mostSevere
        } else {
            mostSevere
        }

        // 저장부터 알림까지는 끊기지 않게 한다. Room 의 insert 는 시작하면 취소되지 않아서, 리시버 한도가 그 사이에
        // 걸리면 행은 남는데 알림과 보호자 보고만 빠진다 — 🔴 이 이력에만 있고 아무도 모르는 문자가 된다.
        return withContext(NonCancellable) {
            val id = dao.insert(entityOf(decided, receivedAt, sender, body))

            // 🟢 은 아무것도 띄우지 않는다. 정상 문자마다 "안전합니다"를 띄우면
            // 경보 피로로 제품이 죽는다 (APP_UX_SPEC 2절).
            if (decided.riskLevel != RiskLevel.SAFE) {
                notifier.notifyScan(scanId = id, riskLevel = decided.riskLevel, sender = sender, linkless = decided.url == null)
                Log.i(TAG, "  알림 표시 id=$id ${decided.riskLevel}")
                // ⑤ 보호자에게 보고 — **알림 뒤, 리시버 예산 밖에서** 따로 돈다. 서버1이 죽어 있으면
                // connect 5초를 그대로 먹는데, 그게 알림 앞에 있으면 알림이 안 뜬다(조사 함정 10).
                // 서버2가 맡았으면(QUEUED) 보내지 않는다 — 보고 주체는 한 건에 하나(P0-3).
                if (reportEvents && !decided.reportedByServer) reportScope.launch { reportEvent(decided, sender) }
            } else {
                Log.i(TAG, "  알림 없음 (SAFE — 이력에만 남긴다) id=$id")
            }
            id
        }
    }

    /**
     * QR 코드 속 링크 하나 — 앱 안 스캐너로 읽었거나, 카메라 앱에서 QR 코드의 링크를 눌러 우리(기본 브라우저)에게 왔다.
     * 판정 순서는 문자 속 링크와 같다(로컬 차단 → gsb-check → analyze → 온디바이스). 다른 점은 셋이다.
     * - 사용자가 화면 앞에서 기다린다. 알림 대신 결과 화면(S3)이 답하고, 🟢 도 화면에 나온다.
     * - 본문이 없다 — `context.source = "QR"`, `smsBody` 없음. 문자 모델이 주소 한 줄을 문자로 읽지 않게 한다.
     * - **보호자 보고는 앱이 직접 한다**(🔴 과 서버가 확인한 🟡 — [tellsGuardian]). 이벤트에 `source = "QR"` 을 실어
     *   보호자 알림이 "QR 코드를 찍었어요"라고 쓴다. analyze 에는 childId 를 싣지 않는다 — 서버2가 보고하면 출처 없이
     *   "문자"로 가고(MISSING_CHILD_ID 로 막는다), 보고 주체도 둘이 된다(P0-3).
     *
     * @return 저장된 이력 행의 id 와 판정.
     */
    suspend fun checkLink(url: String): Pair<Long, RiskLevel> {
        val o = scanOne(url, body = "", rawBody = null, sender = null, budgetMs = QR_BUDGET_MS, source = "QR", reportAs = null)
        Log.i(TAG, "QR 링크 판정 ${o.riskLevel} <- ${o.source} host=${o.host} score=${o.score ?: "-"} 근거=${o.reasons.size}줄")
        val id = withContext(NonCancellable) {
            dao.insert(entityOf(o, System.currentTimeMillis(), sender = null, body = "", origin = ORIGIN_QR)).also {
                if (reportEvents && tellsGuardian(o)) reportScope.launch { reportEvent(o, sender = null, source = ORIGIN_QR) }
            }
        }
        return id to o.riskLevel
    }

    /**
     * QR 코드 판정 가운데 보호자에게 알릴 것. 🔴 은 늘 알린다 — 서버가 끊겨 이 휴대폰에서만 낸 🔴 도 놓치는 쪽이 더 비싸다.
     * 🟡 은 서버가 확인한 것만이다. 격리 분석을 못 해 낸 "분석 보류"와 이 휴대폰에서만 낸 🟡 은 정상 링크에도 나와 보호자 알림을
     * 헛울린다(2026-10-25 실기기: 쉬다 깬 서버가 CJ 택배 조회를 분석 보류로 줬다, 팀장 결정). QR 은 다시 묻지 않으니 이 건은 이력에만 남는다.
     */
    private fun tellsGuardian(o: Outcome): Boolean =
        o.riskLevel == RiskLevel.DANGER || (o.riskLevel == RiskLevel.WARNING && o.source == ScanSource.SERVER)

    private fun entityOf(o: Outcome, receivedAt: Long, sender: String?, body: String, origin: String? = null) = ScanEntity(
        receivedAt = receivedAt,
        sender = sender,
        smsBody = body,
        // 열은 NOT NULL 이다. 빈 문자열 = 링크 없는 문자.
        url = o.url.orEmpty(),
        host = o.host,
        redirectChain = o.redirectChain,
        finalUrl = o.finalUrl,
        riskLevel = o.riskLevel.name,
        title = o.title,
        summary = o.summary,
        reasons = o.reasons,
        decidedBy = o.source.name,
        serverConfirmed = o.serverConfirmed,
        score = o.score,
        analysisId = o.analysisId,
        origin = origin,
    )

    /**
     * 자녀 → 서버1 `POST /v1/events` **폴백**. 서버2가 보고를 맡지 않은 판정(온디바이스·GSB·로컬 차단, 또는
     * `eventDelivery` 가 QUEUED 가 아닌 서버 판정)만 온다. 멱등키는 그 링크의 analyze 에 실었던 UUID 다 — 앱이 예산을
     * 넘겨 포기한 analyze 를 서버2가 끝까지 돌아 늦게 보고해도 서버1에서 같은 이벤트로 합쳐져 보호자 알림이 한 번이다.
     * 전에는 여기서 `app-<uuid>` 를 새로 만들어 같은 문자가 두 건이 됐다. 실패는 로그만(재시도는 ⑧).
     *
     * ⚠️ 서버1이 **같은 키의 더 높은 위험도를 올려 받아야** 성립한다(계약 8-1, work/s1). 먼저 온 보고만 남기는 서버1이면
     * 앱의 🟡 폴백 뒤 서버2의 늦은 🔴, 분석 보류 🟡 뒤 재검사 🔴이 합쳐져 사라지고 보호자는 🔴 푸시를 못 받는다.
     */
    private suspend fun reportEvent(o: Outcome, sender: String?, source: String? = null) {
        val url = o.finalUrl ?: o.url
        val r = runCatching {
            withTimeoutOrNull(REPORT_BUDGET_MS) {
                coreApi.reportEvent(
                    EventRequest(
                        childId = childId, url = url, sender = sender, riskLevel = o.riskLevel,
                        analysisId = o.analysisId,
                        // 서버1은 url 없는 URL_RISK(기본값)를 422 로 거절한다(계약 4-1).
                        eventType = if (url == null) "MESSAGE_SMISHING" else null,
                        source = source,
                    )
                )
            }
        }.onFailure { Log.w(TAG, "  이벤트 보고 실패: ${it.message}") }.getOrNull()
        if (r == null) Log.w(TAG, "  이벤트 보고 못 함(예산 ${REPORT_BUDGET_MS}ms) — 보호자는 이 건을 못 본다")
        else Log.i(TAG, "  이벤트 보고 eventId=${r.eventId ?: "-"} notified=${r.notifiedGuardians}")
    }

    private val _recheckInProgress = MutableStateFlow(false)

    /** 재검사가 도는 동안 true. 홈이 "지금 다시 확인하고 있어요"를 띄운다. */
    val recheckInProgress: StateFlow<Boolean> get() = _recheckInProgress
    private val recheckMutex = Mutex()

    /**
     * 각 행을 마지막으로 물은 재검사 차례. 오래전에 물은 행부터 묻는다 — 한 번도 묻지 않은 행이 맨 앞이고, 같은 차례끼리는
     * 최근 것부터다. 늘 최근 것부터 물으면 답 없는 행 둘이나 또 보류인 행 하나가 앞에 있을 때 그 뒤의 행은 앱을 몇 번
     * 열어도 차례가 오지 않는다. 메모리에만 둔다: 프로세스가 새로 뜨면 다시 최근 것부터다. [recheckMutex] 안에서만 만진다.
     */
    private val lastAskedPass = HashMap<Long, Int>()
    private var recheckPass = 0

    /**
     * ④(b) — 서버에 못 닿아 온디바이스로만 판정한 문자를 **다시 묻는다.**
     *
     * 홈이 "자세한 확인은 나중에 해드릴게요"라고 약속해 놓고 다시 확인하는 코드가 없었다
     * (2026-09-08 검수). 시연 서버가 노트북+핫스팟이라 잠깐 끊기는 일은 실제로 일어나고,
     * 그 문자는 영원히 "이 휴대폰에서만 확인"으로 남았다. 앱을 열 때(홈 onResume) 부른다.
     * 서버가 "분석 보류"로 답한 판정([ScanSource.SERVER_PENDING])도 같이 다시 묻는다 — 격리 분석 환경이 돌아오면 그때 확인된다.
     *
     * 서버가 아직 안 붙어 있으면 멈춘다 — 못 닿는 서버에 오늘치 전부를 던지지 않는다. 답이 없는 행 하나로는
     * 서버가 끊긴 건지 그 링크만 느린 건지 알 수 없어서, **두 행을 내리** 못 받았을 때 멈춘다. 그렇게 일찍 끝난 차례에
     * 묻지 못한 행은 다음 차례에 먼저 묻는다([lastAskedPass]). 분석 보류가 또 보류면
     * 남은 보류 행은 건너뛴다(같은 까닭). 판정이 **올라가면**(예: 🟢→🔴, 보류 🟡→🔴) 알림을 띄우고 보호자에게 보고한다. 내려가면 조용히 행만 고친다 — 이미 본 경고를
     * "사실은 괜찮았어요"로 다시 울리면 두 번 놀라게 할 뿐이다.
     *
     * @return 서버 판정으로 바뀐 행 수.
     */
    suspend fun recheckUnconfirmed(since: Long): Int {
        if (!recheckMutex.tryLock()) return 0
        try {
            val unchecked = dao.uncheckedSince(since)
            if (unchecked.isEmpty()) return 0
            recheckPass++
            lastAskedPass.keys.retainAll(unchecked.map { it.id }.toSet())
            val rows = unchecked.sortedBy { lastAskedPass[it.id] ?: 0 }
            _recheckInProgress.value = true
            Log.i(TAG, "재검사 시작 — 확인이 끝나지 않은 판정 ${rows.size}건")
            var updated = 0
            // 분석 보류 행이 또 보류를 받았다 = 서버2에 격리 분석 환경이 아직 없다. 남은 보류 행도 같은 답이라 묻지 않는다 —
            // 한 행에 gsb-check(GSB 조회 할당량)·analyze 두 번이고, 앱을 열 때마다 오늘치 전부를 돌며 끝나지 않았다(코드리뷰).
            // 온디바이스 행은 계속 묻는다: 서버에 처음 닿는 것이라 보류로라도 바뀌고(한 번뿐), GSB 가 🔴을 줄 수 있다.
            var sandboxDown = false
            var misses = 0
            for (e in rows) {
                val wasPending = e.decidedBy == ScanSource.SERVER_PENDING.name
                if (sandboxDown && wasPending) continue
                val before = runCatching { RiskLevel.valueOf(e.riskLevel) }.getOrDefault(RiskLevel.SAFE)
                // 재검사는 childId 를 싣지 않는다. 실으면 서버2가 느릴 때 앱은 여기서 포기해도 서버2는 끝까지 돌아
                // 보고하고, 앱을 열 때마다 같은 문자가 또 쌓인다(2026-09-14 재검증 A3, 실측 6.56초).
                // 보고는 아래에서 앱이 처음 그 링크에 붙인 analysisId 로 한다 — 멱등이라 재검사를 반복해도,
                // 처음 analyze 를 서버2가 늦게 보고했어도 1건이다(더 높으면 서버1이 그 건을 올린다). 이 키가 없는 옛 행만 새로 만든다.
                val id = e.analysisId ?: newAnalysisId()
                lastAskedPass[e.id] = recheckPass
                val r = withTimeoutOrNull(serverBudgetMs) { askServer(e.url.ifEmpty { null }, e.smsBody, e.sender, id, reportAs = null) }
                if (r == null) {
                    // 첫 행에서 멈추면, 그 링크 하나만 계속 느릴 때 그 뒤의 행들은 앱을 몇 번 열어도 다시 묻지 못한다.
                    if (++misses == 2) {
                        Log.w(TAG, "  재검사 중단 — 서버에 아직 못 닿는다 (${updated}/${rows.size})")
                        break
                    }
                    Log.w(TAG, "  재검사 id=${e.id} 답 없음 — 다음 행을 묻는다")
                    continue
                }
                misses = 0
                if (wasPending && r.source == ScanSource.SERVER_PENDING) {
                    Log.i(TAG, "  재검사 id=${e.id} 또 분석 보류 — 남은 보류 행은 다음에 묻는다")
                    sandboxDown = true
                    continue
                }
                dao.applyServerResult(
                    id = e.id, riskLevel = r.riskLevel.name, title = r.title, summary = r.summary,
                    reasons = r.reasons, decidedBy = r.source.name, serverConfirmed = r.serverConfirmed,
                    score = r.score, analysisId = r.analysisId, redirectChain = r.redirectChain, finalUrl = r.finalUrl,
                )
                updated++
                Log.i(TAG, "  재검사 id=${e.id} ${before} → ${r.riskLevel} <- ${r.source}")
                // 올라갔으면 보호자에게도 보고한다. 🟢 에서만이 아니다 — 분석 보류는 늘 🟡이라(서버2가 🟡일 때만 보류를 단다)
                // 🟢 에서만 보고하면 보류 🟡이 재검사에서 🔴이 돼도 보호자 목록은 🟡에 머물고 🔴 푸시가 없다(코드리뷰).
                // 같은 키라 처음 보고(앱 🟡·서버2 보류 🟡)와 한 건이고, 서버1이 그 건을 🔴으로 올린다(계약 8-1).
                if (severity(r.riskLevel) > severity(before)) {
                    notifier.notifyScan(e.id, r.riskLevel, e.sender, linkless = r.url == null)
                    if (reportEvents) reportScope.launch { reportEvent(r, e.sender) }
                }
            }
            return updated
        } finally {
            _recheckInProgress.value = false
            recheckMutex.unlock()
        }
    }

    /**
     * @param budgetMs 이 링크가 서버를 기다릴 수 있는 시간. 0 이하면 서버에 묻지 않는다.
     * @param rawBody 받은 그대로의 본문. **서버2에는 이걸 보낸다** — 문자 모델은 원문으로 학습했고 원형 문자(ⓘⓈ) 같은
     *   난독화가 그 자체로 신호라서, NFKC 본문을 넣으면 평가셋에서 스미싱 88건 중 68 → 61건으로 떨어진다(2026-10-15 측정).
     *   앱의 규칙(링크 추출·차단목록·온디바이스)과 저장·표시는 정규화한 [body] 그대로다. 재검사는 저장된 정규화 본문을 보낸다.
     *   QR 코드는 본문이 없어 null 이다.
     * @param source 계약의 `context.source`. "SMS" | "QR".
     * @param reportAs 서버2에 넘길 childId — [askServer] 참조.
     */
    private suspend fun scanOne(
        url: String?,
        body: String,
        rawBody: String?,
        sender: String?,
        budgetMs: Long,
        source: String = "SMS",
        reportAs: String? = childId,
    ): Outcome {
        val host = url?.let(OnDeviceHeuristic::hostOf)
        // 문자 속 링크 하나에 키 하나. analyze 요청과, 이 링크로 앱이 하는 모든 보고(timeout·온디바이스·GSB·재검사)가
        // 같이 쓴다. 문자 한 통에 하나가 아닌 이유: 링크가 둘이면 서버2 outbox 가 같은 키에 다른 내용을 받아
        // QUEUE_FAILED 가 되고, 서버1은 먼저 온 쪽(🟡일 수도 있다)만 남겨 🔴 알림이 사라진다.
        val analysisId = newAnalysisId()

        // 1. 로컬 차단목록 — 보호자가 이미 내린 결정. 네트워크보다 앞이고, 뒤집지 않는다.
        val local = policyCache.judge(host)
        if (local is LocalVerdict.Blocked) {
            val guardian = local.byGuardian ?: "보호자"
            return Outcome(
                url = url, host = host,
                riskLevel = RiskLevel.DANGER,
                title = "보호자가 차단한 링크예요",
                // S5 와 같은 문장·같은 출구. 근거는 비운다 — "김보호 님이 차단해 둔 주소예요"는
                // 요약의 반복이고 우리 판단도 아니다. 근거가 비면 S3 는 "이렇게 판단했어요"를 안 그린다.
                summary = "$guardian 님이 이 링크를 열지 않도록 설정해 두셨어요. 꼭 열어야 한다면 $guardian 님에게 물어봐 주세요.",
                reasons = emptyList(),
                source = ScanSource.LOCAL_BLOCK,
                score = 1.0, analysisId = analysisId,
            )
        }

        // 2·3. 서버. 예산을 넘기면 온디바이스로 떨어진다 — 여기서 매달리면 리시버가 ANR 이다.
        val fromServer = withTimeoutOrNull(budgetMs) { askServer(url, rawBody, sender, analysisId, reportAs, source) }
        if (fromServer != null) return fromServer

        // 4. 서버 없음 — APP_UX_SPEC 5절이 요구하는 축소 동작.
        //    (실패 사유는 askServer 안에서 이미 로그로 남겼다. 여기 오면 예산 초과이거나 그 실패다.)
        Log.w(TAG, "  서버 판정 없음(예산 ${budgetMs.coerceAtLeast(0)}ms) — 온디바이스 판정으로 내려간다")
        return onDeviceOutcome(url, host, body, analysisId)
    }

    /** @param reportAs 서버2에 넘길 childId. null 이면 서버2는 이벤트를 보고하지 않는다(MISSING_CHILD_ID). */
    private suspend fun askServer(
        url: String?,
        body: String?,
        sender: String?,
        analysisId: String,
        reportAs: String? = childId,
        source: String = "SMS",
    ): Outcome? {
        val host = url?.let(OnDeviceHeuristic::hostOf)

        // GSB. 위험 신호만 쓴다. safe=true 는 버린다(클래스 주석 참조).
        // 링크 없는 문자는 묻지 않는다 — 빈 url 을 넣으면 서버2가 NOT_PUBLIC_URL 🔴 을 준다.
        val gsb = url?.let { u ->
            runCatching { analysisApi.gsbCheck(GsbCheckRequest(u)) }
                .onFailure { Log.w(TAG, "  gsb-check 실패: ${it.message}") }
                .getOrNull()
        }
        if (gsb != null && !gsb.safe) {
            return Outcome(
                url = url, host = host,
                riskLevel = RiskLevel.DANGER,
                title = "위험한 링크예요",
                summary = "이 링크를 열지 마세요.",
                reasons = listOf(gsbDangerReason(gsb.code, gsb.reason)),
                source = ScanSource.GSB,
                score = 1.0, analysisId = analysisId,
            )
        }
        if (gsb != null && gsb.safe && !trustGsbSafe) {
            Log.i(TAG, "  gsb-check safe=true — 근거로 쓰지 않는다(스텁, API_CONTRACT 9절)")
        }

        // 정밀 분석. 응답 구조가 그대로 신호등 화면(S3)의 데이터 모델이다.
        val r = runCatching {
            analysisApi.analyze(
                AnalyzeRequest(
                    url = url,
                    context = AnalyzeContext(smsBody = body, sender = sender, source = source),
                    childId = reportAs,
                    analysisId = analysisId,
                )
            )
        }.onFailure { Log.w(TAG, "  analyze 실패: ${it.message}") }.getOrNull() ?: return null

        // 서버가 판정을 냈으면 서버가 이긴다 — 리디렉션 추적·페이지 메타·모델을 가진 쪽이고,
        // 앱이 뒤집기 시작하면 아무도 튜닝하지 않은 두 번째 채점기가 생긴다.
        // 다만 **말없이 지나가지는 않는다.** 온디바이스가 위험하다고 본 것을 서버가
        // 안전하다고 하면 둘 중 하나는 틀렸고, 그건 ⑧ 통합에서 확인해야 할 신호다.
        if (url != null && r.riskLevel == RiskLevel.SAFE) {
            val localCheck = OnDeviceHeuristic.judge(url, body.orEmpty(), whitelisted = false)
            if (localCheck.riskLevel == RiskLevel.DANGER) {
                Log.w(
                    TAG,
                    "  ⚠️ 판정 불일치 — 서버 SAFE vs 온디바이스 DANGER(${localCheck.score}). " +
                        "서버를 따르되 기록한다: ${localCheck.reasons.joinToString(" / ")}",
                )
            }
        }

        return Outcome(
            url = url,
            host = host,
            riskLevel = r.riskLevel,
            title = r.title,
            summary = r.summaryMessage,
            // 서버 문장을 앱에서 다시 쓰지 않는다 (METADATA_SCOPE 3절 — 임의로 바꾸면 톤이 깨진다).
            // 자르지도 않는다 — S3 가 3줄만 보여주고 나머지는 S4 로 간다.
            reasons = r.detailReasons,
            // 분석 보류는 서버 판정이지만 확인이 끝난 게 아니다 — 재검사가 다시 묻고, 홈은 "모두 안전"이라 말하지 않는다.
            source = if (r.analysisPending) ScanSource.SERVER_PENDING else ScanSource.SERVER,
            score = r.score,
            // C4 서버는 보낸 값을 그대로 돌려준다. 옛 서버2는 무시하고 새로 만들므로 그 값(서버 로그와 맞는 쪽)을 쓴다.
            analysisId = r.analysisId ?: analysisId,
            redirectChain = r.redirectChain,
            finalUrl = r.finalUrl,
            reportedByServer = r.eventDelivery == "QUEUED",
        )
    }

    private fun onDeviceOutcome(url: String?, host: String?, body: String, analysisId: String): Outcome {
        // 링크 없는 문자는 온디바이스가 볼 것이 없다 — "못 찾았다" 🟢 로 남기고 재검사에 맡긴다.
        val h = if (url == null) OnDeviceHeuristic.Result(RiskLevel.SAFE, 0.0, emptyList())
        else OnDeviceHeuristic.judge(url, body, whitelisted = policyCache.isWhitelisted(host))
        return when (h.riskLevel) {
            RiskLevel.DANGER -> Outcome(
                url, host, RiskLevel.DANGER,
                title = "위험한 링크예요",
                summary = "지금은 자세히 확인할 수 없지만, 이 링크는 열지 않는 것이 좋아요.",
                reasons = h.reasons,
                source = ScanSource.ON_DEVICE, score = h.score, analysisId = analysisId,
            )
            RiskLevel.WARNING -> Outcome(
                url, host, RiskLevel.WARNING,
                title = "확인이 필요한 링크예요",
                summary = "지금은 자세히 확인할 수 없어요. 열기 전에 한 번 더 생각해 주세요.",
                reasons = h.reasons,
                source = ScanSource.ON_DEVICE, score = h.score, analysisId = analysisId,
            )
            // 온디바이스는 "안전"을 선언하지 않는다. 못 찾았을 뿐이다(OnDeviceHeuristic 주석).
            RiskLevel.SAFE -> Outcome(
                url, host, RiskLevel.SAFE,
                title = "이 휴대폰에서만 확인했어요",
                // 재검사 코드가 생기기 전까지 "나중에 확인해 드릴게요"는 지키지 않는 약속이다(APP_WRITING ⑥).
                summary = "자세한 확인은 아직 못 했어요. 열기 전에 한 번 더 살펴봐 주세요.",
                reasons = emptyList(),
                source = ScanSource.ON_DEVICE, score = h.score, analysisId = analysisId,
            )
        }
    }

    /** 서버2가 멱등키로 받는 모양 — 소문자 표준 UUID(계약 C4). `app-` 접두어를 붙이면 422 다. */
    private fun newAnalysisId(): String = java.util.UUID.randomUUID().toString()

    private fun severity(level: RiskLevel): Int = when (level) {
        RiskLevel.SAFE -> 0
        RiskLevel.WARNING -> 1
        RiskLevel.DANGER -> 2
    }

    /** 로그에 전화번호를 통째로 남기지 않는다. 시연 로그가 그대로 발표 자료에 들어간다. */
    private fun maskSender(sender: String?): String {
        if (sender.isNullOrBlank()) return "(없음)"
        val keepHead = 3
        val keepTail = 4
        val hidden = sender.length - keepHead - keepTail
        return if (hidden <= 0) "*".repeat(sender.length)
        else sender.take(keepHead) + "*".repeat(hidden) + sender.takeLast(keepTail)
    }

    private companion object {
        const val TAG = "Meomchit"
    }
}

/**
 * gsb-check 가 위험이라고 할 때 근거 한 줄. **서버 문장을 그대로 보여주지 않는다** — 서버2는 두 경우에 DANGER 를 주고
 * (GSB 악성 목록 등재, 그리고 공용 주소가 아님 = 사설 IP·DNS 가 안 풀림), 후자의 문장 "HTTP/HTTPS 공용 URL만 검사할 수
 * 있습니다."가 고령 사용자의 경고 화면에 그대로 떴다(2026-09-27 병합 검증).
 *
 * 기계용 `code`(계약 C3)로 먼저 가른다. `code` 가 없거나 모르는 값이면(옛 서버2) 서버 문구로 가르고,
 * 그것도 모르면 원래 뜻(신고된 주소)으로 둔다.
 */
internal fun gsbDangerReason(code: String?, serverReason: String?): String {
    val notPublic = when (code) {
        "NOT_PUBLIC_URL" -> true
        "GSB_LISTED" -> false
        else -> serverReason?.contains("공용 URL") == true
    }
    return if (notPublic) "정상적인 인터넷 주소가 아니에요." else "이미 위험하다고 신고된 주소예요."
}
