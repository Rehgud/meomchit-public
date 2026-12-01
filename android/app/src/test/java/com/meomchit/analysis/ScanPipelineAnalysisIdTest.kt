package com.meomchit.analysis

import android.content.ContextWrapper
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.history.ORIGIN_QR
import com.meomchit.history.ScanDao
import com.meomchit.history.ScanEntity
import com.meomchit.network.api.AnalysisApi
import com.meomchit.network.api.CoreApi
import com.meomchit.network.dto.AnalyzeRequest
import com.meomchit.network.dto.AnalyzeResponse
import com.meomchit.network.dto.EventRequest
import com.meomchit.network.dto.EventResponse
import com.meomchit.network.dto.GsbCheckRequest
import com.meomchit.network.dto.GsbCheckResponse
import com.meomchit.network.fake.FakeCoreApi
import com.meomchit.notify.ScanNotifier
import com.meomchit.policy.PolicyCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

/**
 * 계약 C4 — 문자 속 링크 하나에 analysisId 하나. analyze 에 실은 값과 앱의 폴백 보고·재검사 보고가 같은 값이어야
 * 서버1이 늦게 도착한 서버2 보고와 한 건으로 합친다. 앱이 `app-<uuid>` 를 새로 만들던 때는 같은 문자로 보호자 알림이 두 번 갔다.
 */
class ScanPipelineAnalysisIdTest {

    /** analyze 요청은 받지만 앱에는 실패로 돌아온다 — 앱이 예산을 넘겨 포기한 것과 같은 모양(서버2는 끝까지 돈다). */
    private class Server2 : AnalysisApi {
        val analyzed = mutableListOf<AnalyzeRequest>()
        var answer: ((AnalyzeRequest) -> AnalyzeResponse)? = null
        /** 링크마다 서버가 답하는 데 걸리는 시간. */
        var latencyMs: (AnalyzeRequest) -> Long = { 0L }
        var gsbCalls = 0
        override suspend fun gsbCheck(body: GsbCheckRequest): GsbCheckResponse {
            gsbCalls++
            return GsbCheckResponse(safe = true, riskLevel = RiskLevel.SAFE, code = "NOT_LISTED")
        }
        override suspend fun analyze(body: AnalyzeRequest): AnalyzeResponse {
            analyzed += body
            delay(latencyMs(body))
            return answer?.invoke(body) ?: throw IOException("앱 쪽 예산 초과 흉내")
        }
    }

    private class Server1 : CoreApi by FakeCoreApi(latencyMs = 0) {
        val reported = mutableListOf<EventRequest>()
        override suspend fun reportEvent(body: EventRequest): EventResponse {
            reported += body
            return EventResponse(ok = true, notifiedGuardians = 1, eventId = "e${reported.size}")
        }
    }

    private class Dao : ScanDao {
        val rows = mutableMapOf<Long, ScanEntity>()
        var insertTakesMs = 0L
        // Room 의 insert 처럼 다른 스레드에서 끝까지 쓰고, 그 사이 호출한 쪽이 취소됐으면 취소된 채로 돌아온다.
        override suspend fun insert(row: ScanEntity): Long = withContext(Dispatchers.IO) {
            Thread.sleep(insertTakesMs)
            (rows.size + 1L).also { rows[it] = row.copy(id = it) }
        }
        override fun recent(limit: Int): Flow<List<ScanEntity>> = emptyFlow()
        override suspend fun byId(id: Long) = rows[id]
        override fun countSince(since: Long): Flow<Int> = emptyFlow()
        override fun countDangerSince(since: Long): Flow<Int> = emptyFlow()
        override fun countCautionSince(since: Long): Flow<Int> = emptyFlow()
        override fun countUncheckedSince(since: Long): Flow<Int> = emptyFlow()
        override suspend fun latestByHost(host: String, since: Long): ScanEntity? = null
        // SQL 의 `decidedBy IN ('ON_DEVICE', 'SERVER_PENDING') ORDER BY receivedAt DESC` 와 같은 뜻.
        override suspend fun uncheckedSince(since: Long) =
            rows.values.filter { it.decidedBy == "ON_DEVICE" || it.decidedBy == "SERVER_PENDING" }
                .sortedByDescending { it.receivedAt }
        override suspend fun applyServerResult(
            id: Long, riskLevel: String, title: String, summary: String, reasons: List<String>, decidedBy: String,
            serverConfirmed: Boolean, score: Double?, analysisId: String?, redirectChain: List<String>, finalUrl: String?,
        ) {
            rows[id] = rows.getValue(id).copy(
                riskLevel = riskLevel, decidedBy = decidedBy, serverConfirmed = serverConfirmed, analysisId = analysisId,
            )
        }
    }

    private val server2 = Server2()
    private val server1 = Server1()
    private val dao = Dao()
    private val notified = mutableListOf<RiskLevel>()
    private val notifiedLinkless = mutableListOf<Boolean>()

    private fun pipeline(messageBudgetMs: Long) = ScanPipeline(
        analysisApi = server2, coreApi = server1, policyCache = PolicyCache(), dao = dao,
        notifier = object : ScanNotifier(ContextWrapper(null)) {
            override fun notifyScan(scanId: Long, riskLevel: RiskLevel, sender: String?, linkless: Boolean) {
                notified += riskLevel
                notifiedLinkless += linkless
            }
        },
        childId = "child-1",
        // Unconfined — 보고가 onMessage 안에서 끝나 바로 확인할 수 있다(가짜 서버1은 멈추지 않는다).
        reportScope = CoroutineScope(Dispatchers.Unconfined),
        messageBudgetMs = messageBudgetMs,
    )

    private val pipeline = pipeline(messageBudgetMs = 8_000)

    private fun response(req: AnalyzeRequest, level: RiskLevel, pending: Boolean = false) = AnalyzeResponse(
        riskLevel = level, score = 0.5, title = "확인이 필요한 링크예요",
        summaryMessage = "열기 전에 한 번 더 확인해 주세요.",
        analysisId = req.analysisId, eventDelivery = if (pending) "QUEUED" else "MISSING_CHILD_ID", analysisPending = pending,
    )

    @Test fun `서버를 포기한 온디바이스 보고는 analyze 에 실었던 키를 그대로 쓴다`() = runBlocking {
        val id = pipeline.onMessage("01012345678", "[Web발신] 국민지원금 신청 http://kbstarr-security.tk/login", 0L)

        val sent = server2.analyzed.single()
        assertEquals("child-1", sent.childId)
        // 서버2가 422 없이 멱등키로 받는 모양 — 소문자 표준 UUID.
        assertEquals(sent.analysisId, UUID.fromString(sent.analysisId).toString())
        assertEquals(sent.analysisId, server1.reported.single().analysisId)
        assertEquals(sent.analysisId, dao.rows.getValue(id!!).analysisId)
        assertEquals("ON_DEVICE", dao.rows.getValue(id).decidedBy)
    }

    @Test fun `문자 한 통의 예산이 끝나면 기다리던 링크는 끊고 남은 링크는 묻지 않은 채 판정을 남긴다`() = runBlocking {
        // 링크마다 5초씩 기다리던 때는 느린 서버에서 링크 둘이 리시버의 8초를 넘겼고, 판정이 저장도 알림도 없이 사라졌다.
        // 첫 링크는 바로 보류 🟡, 나머지는 1초 뒤에야 🔴 을 준다. 문자 한 통의 예산은 300ms.
        server2.latencyMs = { if (it.url!!.endsWith("/a")) 0L else 1_000L }
        server2.answer = {
            if (it.url!!.endsWith("/a")) response(it, RiskLevel.WARNING, pending = true) else response(it, RiskLevel.DANGER)
        }
        val id = pipeline(messageBudgetMs = 300)
            .onMessage(null, "https://a.example.com/a https://b.example.com/b https://c.example.com/c", 0L)!!

        // 둘째는 물었지만 남은 예산만큼만 기다렸고, 셋째는 묻지도 않았다.
        assertEquals(listOf("https://a.example.com/a", "https://b.example.com/b"), server2.analyzed.map { it.url })
        // 1초 뒤의 🔴 을 기다리지 않았다 — 남은 것 가운데 가장 위험한 첫 링크의 보류 🟡 이 문자의 판정이다.
        assertEquals("SERVER_PENDING", dao.rows.getValue(id).decidedBy)
    }

    @Test fun `예산을 줄여서 부르면 그만큼만 서버를 기다린다 — 다 썼으면 묻지 않고 이 휴대폰의 판정을 남긴다`() = runBlocking {
        // 장문 문자는 보관함에 본문이 들어오기를 기다린 만큼 예산을 줄여서 부른다(MmsInbox). 서버는 🔴 을 줄 준비가 돼 있다.
        server2.answer = { response(it, RiskLevel.DANGER) }
        val id = pipeline.onMessage(null, "https://example.com/a", 0L, budgetMs = 0)!!

        assertTrue(server2.analyzed.isEmpty())
        assertEquals("ON_DEVICE", dao.rows.getValue(id).decidedBy)
        // 길게 줘도 문자 한 통의 예산(여기서는 300ms)보다 오래 기다리지는 않는다.
        server2.latencyMs = { 1_000L }
        val capped = pipeline(messageBudgetMs = 300).onMessage(null, "https://example.com/b", 0L, budgetMs = 60_000)!!
        assertEquals("ON_DEVICE", dao.rows.getValue(capped).decidedBy)
    }

    @Test fun `전부 안전인데 서버가 확인 못 한 링크가 있으면 그 링크를 남겨 다시 묻는다`() = runBlocking {
        // 첫 링크는 바로 🟢, 둘째는 예산 안에 답이 오지 않는다.
        server2.latencyMs = { if (it.url!!.endsWith("/b")) 1_000L else 0L }
        server2.answer = { response(it, RiskLevel.SAFE) }
        val id = pipeline(messageBudgetMs = 300).onMessage(null, "https://a.example.com/a https://b.example.com/b", 0L)!!

        // 확인된 🟢(첫 링크)을 남기면 이 문자는 "확인 끝"이 되고 둘째 링크는 아무도 다시 묻지 않는다.
        val row = dao.rows.getValue(id)
        assertEquals("https://b.example.com/b", row.url)
        assertEquals("ON_DEVICE", row.decidedBy)
        assertFalse(row.serverConfirmed)

        // 앱을 열 때의 재검사가 그 링크를 다시 묻고, 🔴 이면 올려서 보호자에게도 알린다.
        server2.latencyMs = { 0L }
        server2.answer = { response(it, RiskLevel.DANGER) }
        assertEquals(1, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals("https://b.example.com/b", server2.analyzed.last().url)
        assertEquals("DANGER", dao.rows.getValue(id).riskLevel)
        assertEquals(RiskLevel.DANGER, server1.reported.single().riskLevel)
    }

    @Test fun `경고가 나온 문자는 확인 못 한 링크가 있어도 그 경고를 남긴다`() = runBlocking {
        // 확인된 🟡 을 확인 안 된 🟢 으로 바꿔 남기면 재검사가 그 줄을 🟢 으로 덮어쓸 수 있다.
        server2.latencyMs = { if (it.url!!.endsWith("/b")) 1_000L else 0L }
        server2.answer = { response(it, RiskLevel.WARNING) }
        val id = pipeline(messageBudgetMs = 300).onMessage(null, "https://a.example.com/a https://b.example.com/b", 0L)!!

        val row = dao.rows.getValue(id)
        assertEquals("https://a.example.com/a", row.url)
        assertEquals("SERVER", row.decidedBy)
        assertTrue(row.serverConfirmed)
    }

    @Test fun `저장이 시작된 뒤에는 리시버 한도가 걸려도 알림과 보고까지 끝낸다`() = runBlocking {
        // 한도가 저장 도중에 걸리면 행은 남는데(Room 은 쓰던 것을 끝낸다) 알림만 빠졌다 — 🔴 이 이력에만 있는 문자.
        server2.answer = { response(it, RiskLevel.DANGER) }
        dao.insertTakesMs = 300
        val finished = withTimeoutOrNull(100) { pipeline.onMessage(null, "https://example.com/a", 0L) }

        assertEquals(null, finished)
        assertEquals("DANGER", dao.rows.values.single().riskLevel)
        assertEquals(listOf(RiskLevel.DANGER), notified)
        assertEquals(RiskLevel.DANGER, server1.reported.single().riskLevel)
    }

    @Test fun `재검사는 답이 없는 행 하나에서 멈추지 않고, 두 행을 내리 못 받으면 멈춘다`() = runBlocking {
        // 서버에 못 닿은 동안 온 문자 넷. 재검사는 최근 것부터 묻는다.
        val oldest = pipeline.onMessage(null, "https://example.com/oldest", 1L)!!
        val stuckB = pipeline.onMessage(null, "https://example.com/stuck-b", 2L)!!
        val older = pipeline.onMessage(null, "https://example.com/older", 3L)!!
        val stuckA = pipeline.onMessage(null, "https://example.com/stuck-a", 4L)!!

        // 서버가 돌아왔는데 두 링크만 여전히 답이 없다. 첫 행에서 멈추던 때는 그 뒤의 행을 영영 묻지 못했다.
        // 답 없는 행이 둘이어도 사이에 답을 받았으면 서버는 살아 있는 것이다 — 끝까지 묻는다.
        server2.answer = { if ("/stuck-" in it.url!!) throw IOException("이 링크만 실패") else response(it, RiskLevel.DANGER) }
        assertEquals(2, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals("DANGER", dao.rows.getValue(older).riskLevel)
        assertEquals("DANGER", dao.rows.getValue(oldest).riskLevel)
        assertEquals("ON_DEVICE", dao.rows.getValue(stuckA).decidedBy)
        assertEquals("ON_DEVICE", dao.rows.getValue(stuckB).decidedBy)

        // 서버가 끊겼으면 두 행만 묻고 멈춘다 — 오늘치 전부를 5초씩 기다리지 않는다.
        server2.answer = null
        pipeline.onMessage(null, "https://example.com/p", 5L)
        pipeline.onMessage(null, "https://example.com/q", 6L)
        val before = server2.analyzed.size
        assertEquals(0, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals(listOf("https://example.com/q", "https://example.com/p"), server2.analyzed.drop(before).map { it.url })
    }

    @Test fun `재검사는 지난번에 묻지 못한 행부터 묻는다 — 답 없는 행들이 앞을 막아도 뒤의 행에 차례가 온다`() = runBlocking {
        // 서버에 못 닿은 동안 온 문자 셋. 뒤의 둘은 서버가 돌아온 뒤에도 답이 없다.
        val x = pipeline.onMessage(null, "https://example.com/x", 1L)!!
        pipeline.onMessage(null, "https://example.com/stuck-b", 2L)
        pipeline.onMessage(null, "https://example.com/stuck-a", 3L)
        server2.answer = { if ("/stuck-" in it.url!!) throw IOException("이 링크만 실패") else response(it, RiskLevel.DANGER) }

        // 첫 차례: 최근 두 행이 내리 답이 없어 멈춘다. x 는 묻지 못했다.
        assertEquals(0, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals("ON_DEVICE", dao.rows.getValue(x).decidedBy)

        // 다음 차례에는 x 부터 묻는다. 늘 최근 것부터 물으면 x 는 앱을 몇 번 열어도 차례가 오지 않았다.
        assertEquals(1, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals("DANGER", dao.rows.getValue(x).riskLevel)
        assertEquals(RiskLevel.DANGER, server1.reported.single().riskLevel)
    }

    @Test fun `또 보류인 행 때문에 건너뛴 보류 행은 다음 재검사에서 먼저 묻는다`() = runBlocking {
        server2.answer = { response(it, RiskLevel.WARNING, pending = true) }
        val old = pipeline.onMessage(null, "https://example.com/old", 1L)!!
        pipeline.onMessage(null, "https://example.com/heavy", 2L)

        // 격리 분석이 돌아왔지만 최근 문자의 무거운 페이지는 여전히 보류다.
        server2.answer = {
            if (it.url!!.endsWith("/heavy")) response(it, RiskLevel.WARNING, pending = true) else response(it, RiskLevel.DANGER)
        }
        assertEquals(0, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals("SERVER_PENDING", dao.rows.getValue(old).decidedBy)

        assertEquals(1, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals("DANGER", dao.rows.getValue(old).riskLevel)
    }

    @Test fun `링크마다 키가 다르다 — 같은 키면 서버2 outbox 가 두 번째를 거절한다`() = runBlocking {
        pipeline.onMessage(null, "http://kbstarr-security.tk/a 그리고 http://some-promo.tk/b", 0L)
        val ids = server2.analyzed.map { it.analysisId }
        assertEquals(2, ids.toSet().size)
    }

    @Test fun `재검사는 처음 키로 다시 묻고, 그 키로 보고한다`() = runBlocking {
        // 온디바이스가 🟢 로 본 문자 — 처음에는 보고하지 않는다.
        val id = pipeline.onMessage(null, "https://example.com/notice", 0L)!!
        val first = server2.analyzed.single().analysisId
        assertTrue(server1.reported.isEmpty())

        server2.answer = { response(it, RiskLevel.WARNING) }
        assertEquals(1, pipeline.recheckUnconfirmed(since = 0L))

        val again = server2.analyzed.last()
        assertEquals(first, again.analysisId)
        assertEquals(null, again.childId)
        assertEquals(first, server1.reported.single().analysisId)
        assertEquals(first, dao.rows.getValue(id).analysisId)
    }

    @Test fun `분석 보류는 서버 판정이어도 확인된 게 아니라 재검사 대상으로 남는다`() = runBlocking {
        server2.answer = { response(it, RiskLevel.WARNING, pending = true) }
        val id = pipeline.onMessage(null, "https://example.com/notice", 0L)!!
        val row = dao.rows.getValue(id)
        assertEquals("SERVER_PENDING", row.decidedBy)
        assertFalse(row.serverConfirmed)

        // 재검사가 또 보류를 받으면 그대로 확인 안 된 채로 — 1 로 박으면 홈이 "모두 안전"이라 말할 수 있다.
        assertEquals(0, pipeline.recheckUnconfirmed(since = 0L))
        assertFalse(dao.rows.getValue(id).serverConfirmed)

        server2.answer = { response(it, RiskLevel.WARNING) }
        pipeline.recheckUnconfirmed(since = 0L)
        val done = dao.rows.getValue(id)
        assertEquals("SERVER", done.decidedBy)
        assertTrue(done.serverConfirmed)
        assertNotNull(done.analysisId)
    }

    @Test fun `분석 보류 WARNING 이 재검사에서 DANGER 가 되면 같은 키로 보호자에게 보고한다`() = runBlocking {
        // 서버2가 보류 🟡을 대기열에 넣었다(QUEUED) — 앱은 처음에 보고하지 않는다.
        server2.answer = { response(it, RiskLevel.WARNING, pending = true) }
        pipeline.onMessage(null, "https://example.com/notice", 0L)
        val first = server2.analyzed.single().analysisId
        assertTrue(server1.reported.isEmpty())

        // 격리 분석 환경이 돌아왔다. 🟢 에서 오른 것만 보고하던 때는 여기서 보호자에게 아무것도 가지 않았다.
        server2.answer = { response(it, RiskLevel.DANGER) }
        assertEquals(1, pipeline.recheckUnconfirmed(since = 0L))
        val sent = server1.reported.single()
        assertEquals(RiskLevel.DANGER, sent.riskLevel)
        assertEquals(first, sent.analysisId)
    }

    @Test fun `보류가 또 보류면 남은 보류 행은 묻지 않고, 온디바이스 행은 묻는다`() = runBlocking {
        server2.answer = { response(it, RiskLevel.WARNING, pending = true) }
        pipeline.onMessage(null, "https://example.com/a", 0L)
        pipeline.onMessage(null, "https://example.com/b", 0L)
        server2.answer = null
        val onDevice = pipeline.onMessage(null, "https://example.com/c", 0L)!!
        assertEquals("ON_DEVICE", dao.rows.getValue(onDevice).decidedBy)

        server2.answer = { response(it, RiskLevel.WARNING, pending = true) }
        val before = server2.analyzed.size
        // 첫 보류 행(또 보류) → 둘째 보류 행은 건너뜀 → 온디바이스 행은 보류로 바뀐다.
        assertEquals(1, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals(2, server2.analyzed.size - before)
        assertEquals("SERVER_PENDING", dao.rows.getValue(onDevice).decidedBy)
    }

    @Test fun `링크 없는 문자는 본문만 묻고 gsb 는 건너뛰며, 재검사로 오르면 MESSAGE_SMISHING 으로 보고한다`() = runBlocking {
        val id = pipeline.onMessage("01012345678", "고객님 카드가 해외에서 승인되었습니다. 본인이 아니면 고객센터로 전화 주세요", 0L)!!
        val sent = server2.analyzed.single()
        assertEquals(null, sent.url)
        assertEquals("child-1", sent.childId)
        assertEquals(0, server2.gsbCalls)          // 빈 url 로 물으면 서버2가 NOT_PUBLIC_URL 🔴 을 준다
        val row = dao.rows.getValue(id)
        assertEquals("", row.url)
        assertEquals(null, row.host)
        assertEquals("ON_DEVICE", row.decidedBy)   // 서버가 못 답했다 — 온디바이스는 본문만으로 판정하지 않는다
        assertTrue(server1.reported.isEmpty())

        server2.answer = { response(it, RiskLevel.DANGER) }
        assertEquals(1, pipeline.recheckUnconfirmed(since = 0L))
        assertEquals(null, server2.analyzed.last().url)
        val ev = server1.reported.single()
        assertEquals(null, ev.url)                 // URL_RISK 에 url 이 없으면 서버1이 422
        assertEquals("MESSAGE_SMISHING", ev.eventType)
        assertEquals(sent.analysisId, ev.analysisId)
        assertEquals(listOf(true), notifiedLinkless)
        assertEquals(0, server2.gsbCalls)
    }

    @Test fun `서버에는 받은 그대로의 본문을 보내고 저장은 정규화한 본문으로 한다`() = runBlocking {
        // 문자 모델은 원문으로 학습했다 — NFKC 는 원형 문자 난독화(신호)를 지우고 'ㅋ' 를 첫소리 자모로 바꾼다.
        val raw = "ⓚⓑ은행 ㅋㅋ 고객님 계좌 확인 바랍니다"
        val id = pipeline.onMessage(null, raw, 0L)!!
        assertEquals(raw, server2.analyzed.single().context?.smsBody)
        assertEquals(java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC), dao.rows.getValue(id).smsBody)

        // 링크 있는 문자도 같다.
        val withLink = "ⓚⓑ은행 계좌 확인 https://example.com/x"
        pipeline.onMessage(null, withLink, 1L)
        assertEquals(withLink, server2.analyzed.last().context?.smsBody)
        assertEquals("https://example.com/x", server2.analyzed.last().url)
    }

    @Test fun `본문이 빈 문자는 묻지도 남기지도 않는다`() = runBlocking {
        assertEquals(null, pipeline.onMessage(null, "  ", 0L))
        assertTrue(server2.analyzed.isEmpty())
        assertTrue(dao.rows.isEmpty())
    }

    @Test fun `QR 코드 링크는 본문 없이 QR 로 묻고, 알림 없이 QR 행으로 남으며 보호자 보고는 앱이 출처를 실어 한다`() = runBlocking {
        server2.answer = { response(it, RiskLevel.WARNING) }
        val (id, level) = pipeline.checkLink("https://qr.example.com/pay")

        val sent = server2.analyzed.single()
        assertEquals("QR", sent.context?.source)
        assertEquals(null, sent.context?.smsBody)
        // childId 를 실으면 서버2가 출처 없이 보고해 보호자 알림이 "문자가 왔어요"가 되고, 보고 주체도 둘이 된다.
        assertEquals(null, sent.childId)
        assertEquals(RiskLevel.WARNING, level)
        assertTrue(notified.isEmpty())
        val reported = server1.reported.single()
        assertEquals(ORIGIN_QR, reported.source)
        assertEquals(sent.analysisId, reported.analysisId)
        assertEquals(ORIGIN_QR, dao.rows.getValue(id).origin)
    }

    @Test fun `안전한 QR 코드는 보호자에게 보고하지 않는다`() = runBlocking {
        server2.answer = { response(it, RiskLevel.SAFE) }
        pipeline.checkLink("https://qr.example.com/menu")
        assertTrue(server1.reported.isEmpty())
    }

    @Test fun `분석 보류인 주의 판정 QR 코드는 보호자에게 보고하지 않는다`() = runBlocking {
        // 2026-10-25 실기기: 쉬다 깬 배포 서버가 CJ 택배 조회를 분석 보류 🟡 로 줬고, 보호자에게 "확인이 필요한 QR 코드"가 갔다.
        server2.answer = { response(it, RiskLevel.WARNING, pending = true) }
        val (_, level) = pipeline.checkLink("https://www.cjlogistics.com/ko/tool/parcel")
        assertEquals(RiskLevel.WARNING, level)
        assertTrue(server1.reported.isEmpty())
    }
}
