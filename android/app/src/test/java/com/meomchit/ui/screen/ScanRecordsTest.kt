package com.meomchit.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 발신번호 표기. 11자리 숫자 덩어리는 고령 사용자가 한 번에 못 읽는다 —
 * 눈으로 자릿수를 세게 된다. 통신사·문자 앱이 전부 하이픈을 넣어 보여주므로
 * 여기만 안 넣으면 "내가 받은 그 번호가 맞나"를 대조할 수 없다.
 *
 * **모르는 형태를 건드리지 않는 것**이 이 함수의 절반이다. 발신자는 번호가 아닐 수도 있다.
 */
class ScanRecordsTest {

    @Test fun `휴대폰 번호`() {
        assertEquals("010-9999-8888", ScanRecords.formatSender("01099998888"))
        assertEquals("011-234-5678", ScanRecords.formatSender("0112345678"))
    }

    @Test fun `국제 표기로 와도 국내 표기로 되돌린다`() {
        // TOA 가 국제 TON 이면 +82 로 온다 (에뮬레이터·해외 로밍에서 실제로 관측된다)
        assertEquals("010-1234-5678", ScanRecords.formatSender("+821012345678"))
    }

    @Test fun `서울 번호와 대표번호`() {
        assertEquals("02-1234-5678", ScanRecords.formatSender("0212345678"))
        assertEquals("02-123-4567", ScanRecords.formatSender("021234567"))
        assertEquals("1588-1255", ScanRecords.formatSender("15881255"))
    }

    @Test fun `이미 하이픈이 있으면 그대로 다시 만든다`() {
        assertEquals("010-1234-5678", ScanRecords.formatSender("010-1234-5678"))
    }

    @Test fun `기관명 발신자는 건드리지 않는다`() {
        // 알파뉴메릭 발신자. 숫자 규칙을 들이대면 이름이 망가진다.
        assertEquals("KB국민은행", ScanRecords.formatSender("KB국민은행"))
        assertEquals("Web발신", ScanRecords.formatSender("Web발신"))
    }

    @Test fun `모르는 자릿수는 원본 그대로`() {
        assertEquals("12345", ScanRecords.formatSender("12345"))
        assertEquals("070123456789", ScanRecords.formatSender("070123456789"))
    }

    // ── 시각 표기 ──
    // 시각만 있으면 며칠치 이력이 전부 오늘처럼 읽힌다. 오늘은 시각만, 어제는 "어제", 그 전은 날짜.

    private val seoul: ZoneId = ZoneId.of("Asia/Seoul")
    private val today: LocalDate = LocalDate.of(2026, 9, 8)
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(seoul).toInstant().toEpochMilli()

    @Test fun `오늘은 시각만`() {
        assertEquals("오후 11:05", ScanRecords.whenText(at(2026, 9, 8, 23, 5), seoul, today))
        assertEquals("오전 9:41", ScanRecords.whenText(at(2026, 9, 8, 9, 41), seoul, today))
    }

    @Test fun `어제는 어제라고 말한다`() {
        assertEquals("어제 오후 11:05", ScanRecords.whenText(at(2026, 9, 7, 23, 5), seoul, today))
    }

    @Test fun `그 전은 날짜를 붙인다`() {
        assertEquals("9월 5일 오후 2:20", ScanRecords.whenText(at(2026, 9, 5, 14, 20), seoul, today))
        assertEquals("12월 31일 오전 12:00", ScanRecords.whenText(at(2025, 12, 31, 0, 0), seoul, today))
    }

    @Test fun `자정 직후는 그날이다`() {
        // 어제 23:59 와 오늘 00:01 은 2분 차이지만 다른 날이다 — "오늘 0건" 집계와 같은 경계를 쓴다.
        assertEquals("어제 오후 11:59", ScanRecords.whenText(at(2026, 9, 7, 23, 59), seoul, today))
        assertEquals("오전 12:01", ScanRecords.whenText(at(2026, 9, 8, 0, 1), seoul, today))
    }
}
