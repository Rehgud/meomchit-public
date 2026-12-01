package com.meomchit.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrLinkTest {
    // ── 주소는 고치지 않는다: 잘라서 열면 엉뚱한 화면이 뜬다 ──
    @Test fun wholeUrlAsIs() =
        assertEquals("https://example.com/a?b=1&c=%EA%B0%80", linkInQr("https://example.com/a?b=1&c=%EA%B0%80"))

    @Test fun keepsCaseAndHangulPath() =
        assertEquals("HTTPS://Example.com/이벤트|1", linkInQr("  HTTPS://Example.com/이벤트|1 \n"))

    @Test fun linkInsideText() = assertEquals("https://x.kr/c", linkInQr("쿠폰 받기 https://x.kr/c 지금"))

    // ── 스킴 없는 www 주소 한 줄(전단지) ──
    @Test fun bareWww() = assertEquals("http://www.example.co.kr/event", linkInQr("www.example.co.kr/event"))

    // ── 링크가 아닌 QR 코드: 문자용 추출기라면 pass.com 이 링크가 된다 ──
    @Test fun wifiPasswordIsNotALink() = assertNull(linkInQr("WIFI:S:우리집;T:WPA;P:pass.com;;"))

    @Test fun plainText() = assertNull(linkInQr("안녕하세요 반갑습니다"))

    @Test fun schemeOnly() = assertNull(linkInQr("https://"))

    @Test fun otherScheme() = assertNull(linkInQr("tel:01012345678"))
}
