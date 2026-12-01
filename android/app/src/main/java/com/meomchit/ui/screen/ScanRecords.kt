package com.meomchit.ui.screen

import com.meomchit.analysis.ScanSource
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.history.ORIGIN_QR
import com.meomchit.history.ScanEntity
import com.meomchit.sms.SmsUrlExtractor
import com.meomchit.ui.component.Signal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 저장된 검사 이력 한 행 → 홈 목록의 한 줄.
 *
 * **표시 문자열은 DB 에 없고 여기서 만든다.** `"오후 11:05 · 차단됨"` 을 저장했다면
 * 문구를 고치는 순간 옛날 행만 옛 문구로 남는다. 원본(시각 · 판정 주체)만 저장하고
 * 문장은 매번 조립한다.
 */
object ScanRecords {

    /** 24시간제를 쓰지 않는다 — 고령 사용자에게 "23:05"는 한 번 더 변환을 요구한다. */
    private val TIME = DateTimeFormatter.ofPattern("a h:mm", Locale.KOREA)
    private val DATE_TIME = DateTimeFormatter.ofPattern("M월 d일 a h:mm", Locale.KOREA)

    fun toRecord(e: ScanEntity): ScanRecord = ScanRecord(
        title = titleOf(e),
        meta = metaOf(e),
        signal = signalOf(e.riskLevel),
        url = e.url.ifEmpty { null },
        reasons = e.reasons,
        redirectChain = e.redirectChain,
        finalUrl = e.finalUrl,
        analysisId = e.analysisId,
        addressLabel = addressLabelOf(e),
    )

    /** 상세 시트(S4)에서 첫 주소의 이름. QR 코드에는 문자가 없다. */
    fun addressLabelOf(e: ScanEntity): String = if (e.origin == ORIGIN_QR) "QR 코드에 있던 주소" else "문자에 있던 주소"

    /**
     * `"오후 11:05"` · `"어제 오후 11:05"` · `"9월 5일 오후 2:20"`.
     *
     * 시각만 있으면 며칠치 이력이 전부 오늘처럼 읽힌다 — 실제 데이터 홈에서 "오늘 검사한 문자 0건"
     * 바로 아래 "오전 1:07 · 안전" 행이 찍혔다(2026-09-08). 밤 11시 문자의 알림을 다음날 아침에
     * 누르는 고령 사용자에게 S3 의 "오후 11:05" 도 같은 문제다. 은행 앱 거래내역이 날짜를 반드시
     * 붙이는 이유가 정확히 이 혼동이다. 12시간제·하이픈 규칙(APP_WRITING 3절)은 그대로다.
     *
     * @param today 테스트에서 고정하기 위한 값. 제품 코드는 기본값을 쓴다.
     */
    fun whenText(
        epochMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): String {
        val at = runCatching { Instant.ofEpochMilli(epochMs).atZone(zone) }.getOrNull() ?: return ""
        val date = at.toLocalDate()
        return when {
            date == today -> at.format(TIME)
            date == today.minusDays(1) -> "어제 " + at.format(TIME)
            else -> at.format(DATE_TIME)
        }
    }

    /**
     * `"오후 11:05 · 010-1234-5678에서 온 문자"` — 경고 화면(S3)이 **어느 문자 이야기인지**
     * 짚어주는 한 줄. 목록의 [metaOf] 와 달리 판정 상태가 아니라 **출처**를 말한다.
     * 알림을 탭해 들어온 사용자에게 필요한 것은 "이게 뭐지"가 아니라 "아까 그 문자구나"다.
     */
    fun messageMetaOf(e: ScanEntity): String {
        val time = whenText(e.receivedAt)
        // QR 코드에는 보낸 사람이 없다. "받은 문자"라고 하면 사용자가 문자 앱에서 그 문자를 찾는다.
        if (e.origin == ORIGIN_QR) return if (time.isNotBlank()) "${time}에 확인한 QR 코드" else "확인한 QR 코드"
        val sender = e.sender?.takeIf { it.isNotBlank() }?.let(::formatSender)
        // 조사는 앞말에 붙여 쓴다. "010-1234-5678 에서"(X) → "010-1234-5678에서"(O)
        return when {
            sender != null && time.isNotBlank() -> "$time · ${sender}에서 온 문자"
            sender != null -> "${sender}에서 온 문자"
            time.isNotBlank() -> "${time}에 받은 문자"
            else -> "받은 문자"
        }
    }

    /**
     * `01099998888` → `010-9999-8888`.
     *
     * 11자리 숫자 덩어리는 고령 사용자가 한 번에 못 읽는다 — 눈으로 자릿수를 세게 된다.
     * 통신사·문자 앱이 전부 하이픈을 넣어 보여주므로, 여기만 안 넣으면
     * "내가 받은 그 번호가 맞나"를 대조할 수 없다.
     *
     * **모르는 형태는 손대지 않는다.** 발신자는 번호가 아닐 수도 있다
     * (`KB국민은행` 같은 알파뉴메릭 발신자). 규칙에 안 맞으면 원본 그대로 돌려준다.
     */
    fun formatSender(raw: String): String {
        // 국제 표기로 오는 경우가 실제로 있다 — TOA 가 국제 TON 이면 `+82 10...` 로 온다.
        val local = if (raw.startsWith("+82")) "0" + raw.removePrefix("+82").trimStart() else raw
        if (local.any { !it.isDigit() && it != '-' && it != ' ' }) return raw
        val d = local.filter { it.isDigit() }
        return when {
            d.length == 11 && d.startsWith("01") -> "${d.take(3)}-${d.substring(3, 7)}-${d.takeLast(4)}"
            d.length == 10 && d.startsWith("02") -> "${d.take(2)}-${d.substring(2, 6)}-${d.takeLast(4)}"
            d.length == 10 && d.startsWith("01") -> "${d.take(3)}-${d.substring(3, 6)}-${d.takeLast(4)}"
            d.length == 9 && d.startsWith("02") -> "${d.take(2)}-${d.substring(2, 5)}-${d.takeLast(4)}"
            // 15xx·16xx·18xx 대표번호
            d.length == 8 && d.take(2) in setOf("15", "16", "18") -> "${d.take(4)}-${d.takeLast(4)}"
            else -> raw
        }
    }

    fun signalOf(riskLevel: String): Signal = when (riskLevel) {
        RiskLevel.DANGER.name -> Signal.DANGER
        RiskLevel.WARNING.name -> Signal.CAUTION
        else -> Signal.SAFE
    }

    /**
     * 문자 본문에서 사람이 알아볼 한 줄을 만든다.
     *
     * URL 을 빼는 것이 핵심이다 — 제목에 `kbstarr-security.tk` 가 들어가면
     * 고령 사용자에게 "kbstar 가 보이니 진짜"로 읽힌다(APP_UX_SPEC 4절).
     * `[Web발신]` 은 통신사가 붙이는 꼬리표라 내용이 아니다.
     */
    private fun titleOf(e: ScanEntity): String {
        // 주소를 제목으로 쓰지 않는다 — 위와 같은 까닭이다. 어느 QR 코드였는지는 시각이 말한다.
        if (e.origin == ORIGIN_QR) return "QR 코드"
        val cleaned = SmsUrlExtractor.stripUrls(e.smsBody)
            .replace(Regex("\\[\\s*(Web발신|국제발신)\\s*]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isNotBlank()) return if (cleaned.length <= 30) cleaned else cleaned.take(29) + "…"
        return e.sender?.takeIf { it.isNotBlank() } ?: "링크만 있는 문자"
    }

    /**
     * `"오후 11:05 · 차단됨"`. 가운뎃점 앞뒤 공백 1칸(RecordRow 계약).
     *
     * 두 번째 토큰은 **이 판정을 무엇이 내렸는지**를 말한다. 특히
     * "이 휴대폰에서만 확인" 은 서버에 못 닿았다는 뜻이라 반드시 보여야 한다 —
     * 안 쓰면 초록 신호가 "서버가 안전하다고 했다"로 읽힌다(APP_UX_SPEC 5절).
     * 이 꼬리표들은 앱에서 명사형 종결이 허용되는 유일한 자리다(APP_WRITING 3절).
     *
     * 판단 기준을 `serverConfirmed` 가 아니라 [ScanSource.ON_DEVICE] 로 두는 이유:
     * 로컬 차단목록·화이트리스트 히트도 서버를 안 타므로 `serverConfirmed=false` 지만
     * 그건 **일부러 안 물어본 것**이지 못 닿은 게 아니다. 그걸 축소 동작으로 표시하면
     * 정상 문자 하나에 홈이 "지금은 이 휴대폰에서만 검사하고 있어요"로 바뀐다.
     *
     * 분석 보류([ScanSource.SERVER_PENDING])에는 꼬리표를 달지 않는다. 서버에 닿았으니 "이 휴대폰에서만 확인"은 거짓이고,
     * 이 꼬리표가 막으려던 오독(초록 = 서버가 안전하다고 했다)이 없다 — 분석 보류는 🟢 이 아니다. 확인하지 못했다는 말은
     * 서버 근거 줄이 한다. 재검사·홈의 "모두 안전해요" 판단에는 ON_DEVICE 와 같이 들어간다(ScanDao).
     */
    private fun metaOf(e: ScanEntity): String {
        val time = whenText(e.receivedAt)
        val note = when (e.decidedBy) {
            ScanSource.LOCAL_BLOCK.name -> "차단됨"
            ScanSource.ON_DEVICE.name -> "이 휴대폰에서만 확인"
            else -> null
        }
        return listOfNotNull(time.ifBlank { null }, note).joinToString(" · ")
    }
}
