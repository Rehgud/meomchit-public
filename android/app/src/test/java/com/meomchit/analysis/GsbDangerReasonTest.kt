package com.meomchit.analysis

import org.junit.Assert.assertEquals
import org.junit.Test

class GsbDangerReasonTest {
    private val notPublic = "정상적인 인터넷 주소가 아니에요."
    private val reported = "이미 위험하다고 신고된 주소예요."

    // ── 계약 C3: code 가 먼저다 ──
    @Test fun codeNotPublicUrl() = assertEquals(notPublic, gsbDangerReason("NOT_PUBLIC_URL", null))

    @Test fun codeGsbListed() = assertEquals(reported, gsbDangerReason("GSB_LISTED", null))

    @Test fun codeBeatsServerText() {
        // 서버 문구가 바뀌거나 섞여도 기계용 코드가 이긴다 — 문구로 가르던 것이 틀린 근거를 띄운 원인이었다.
        assertEquals(reported, gsbDangerReason("GSB_LISTED", "HTTP/HTTPS 공용 URL만 검사할 수 있습니다."))
        assertEquals(notPublic, gsbDangerReason("NOT_PUBLIC_URL", "Google Safe Browsing 악성 등록"))
    }

    // ── code 없는 옛 서버2·모르는 코드: 서버 문구로, 그것도 모르면 신고된 주소 ──
    @Test fun notPublicAddressIsNotCalledReported() =
        assertEquals(notPublic, gsbDangerReason(null, "HTTP/HTTPS 공용 URL만 검사할 수 있습니다."))

    @Test fun gsbListedIsReported() =
        assertEquals(reported, gsbDangerReason(null, "Google Safe Browsing 악성 URL 데이터베이스에 등록된 주소입니다."))

    @Test fun unknownCodeFallsBackToText() =
        assertEquals(notPublic, gsbDangerReason("SOMETHING_NEW", "HTTP/HTTPS 공용 URL만 검사할 수 있습니다."))

    @Test fun unknownOrMissingFallsBackToReported() {
        assertEquals(reported, gsbDangerReason(null, null))
        assertEquals(reported, gsbDangerReason(null, "something else"))
    }
}
