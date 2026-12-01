package com.meomchit.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ③단계에서 이 프로젝트에 처음 들어온 단위 테스트.
 *
 * 왜 여기만 테스트하나: `SmsUrlExtractor` 는 **오탐 경계가 에뮬레이터 루프로 안 보이는**
 * 유일한 부품이다. 문자 몇 통을 넣어보는 것으로는 "보고서.zip 을 링크로 오인하는가"를
 * 확인할 수 없고, 그 오탐은 고령 사용자에게 **정상 문자에 경고가 뜨는 것**으로 나타난다.
 * 나머지(리시버·알림·Room)는 화면과 logcat 으로 눈에 보이므로 APP_DEV_PROCESS 2절의
 * 검증 루프로 충분하다.
 *
 * 안드로이드 API 를 쓰지 않는 순수 코틀린이라 JVM 에서 그대로 돈다:
 *     ./gradlew testDebugUnitTest
 */
class SmsUrlExtractorTest {

    // ── 찾아야 하는 것 ────────────────────────────────────────

    @Test fun `스킴 있는 평범한 링크`() {
        assertEquals(
            listOf("http://kbstarr-security.tk/login"),
            SmsUrlExtractor.extract("[Web발신] 국민지원금 신청 안내 http://kbstarr-security.tk/login"),
        )
    }

    @Test fun `스킴 없는 주소도 잡는다`() {
        assertEquals(
            listOf("http://kbstarr-login.xyz/verify"),
            SmsUrlExtractor.extract("긴급 계정 정지 안내 kbstarr-login.xyz/verify 즉시 확인"),
        )
    }

    @Test fun `한글이 링크 앞에 바로 붙어도 잡는다`() {
        assertEquals(
            listOf("http://a-bank.tk/x"),
            SmsUrlExtractor.extract("지금확인http://a-bank.tk/x"),
        )
    }

    @Test fun `한글이 링크 뒤에 붙으면 거기서 끊는다`() {
        assertEquals(
            listOf("http://a-bank.tk/x"),
            SmsUrlExtractor.extract("http://a-bank.tk/x확인바랍니다"),
        )
    }

    @Test fun `문장 끝 마침표는 주소에 넣지 않는다`() {
        assertEquals(
            listOf("https://www.naver.com/news"),
            SmsUrlExtractor.extract("자세한 내용은 https://www.naver.com/news. 감사합니다"),
        )
    }

    @Test fun `단축 URL`() {
        assertEquals(listOf("http://bit.ly/test123"), SmsUrlExtractor.extract("확인 bit.ly/test123"))
    }

    @Test fun `대문자는 소문자로 정규화한다`() {
        assertEquals(listOf("http://kbstar.com/a"), SmsUrlExtractor.extract("HTTP://KBSTAR.COM/a"))
    }

    // ── 잡으면 안 되는 것 (오탐이 제일 비싸다) ─────────────────

    @Test fun `파일 이름을 링크로 보지 않는다`() {
        assertTrue(SmsUrlExtractor.extract("보고서.zip 확인해줘").isEmpty())
        assertTrue(SmsUrlExtractor.extract("영상.mov 보냈어요").isEmpty())
    }

    @Test fun `숫자와 소수점은 링크가 아니다`() {
        assertTrue(SmsUrlExtractor.extract("버전 1.5 로 올렸습니다").isEmpty())
        assertTrue(SmsUrlExtractor.extract("오후 2.30 에 뵙겠습니다").isEmpty())
    }

    @Test fun `이메일 주소의 도메인을 링크로 보지 않는다`() {
        assertTrue(SmsUrlExtractor.extract("문의는 help@naver.com 으로 주세요").isEmpty())
    }

    @Test fun `모르는 TLD 는 스킴이 있을 때만 잡는다`() {
        assertTrue(SmsUrlExtractor.extract("주소는 example.internal 입니다").isEmpty())
        assertEquals(
            listOf("http://example.internal/x"),
            SmsUrlExtractor.extract("주소는 http://example.internal/x 입니다"),
        )
    }

    // ── 개수 제한 · 중복 ──────────────────────────────────────

    @Test fun `중복은 한 번만 센다`() {
        assertEquals(
            listOf("http://a.tk/1"),
            SmsUrlExtractor.extract("http://a.tk/1 그리고 http://a.tk/1"),
        )
    }

    @Test fun `상한을 넘지 않는다`() {
        val many = (1..10).joinToString(" ") { "http://a$it.tk/x" }
        assertEquals(SmsUrlExtractor.MAX_URLS_PER_SMS, SmsUrlExtractor.extract(many).size)
    }

    @Test fun `링크가 없으면 빈 목록`() {
        assertTrue(SmsUrlExtractor.extract("어머니 오늘 저녁에 들를게요").isEmpty())
        assertTrue(SmsUrlExtractor.extract(null).isEmpty())
        assertTrue(SmsUrlExtractor.extract("   ").isEmpty())
    }

    // ── 제목 만들기 (홈 목록) ─────────────────────────────────
    // 여기가 틀리면 APP_UX_SPEC 4절이 금지한 화면이 나온다 —
    // 목록 제목에 `kbstarr-security.tk` 가 남아 "kbstar 가 보이니 진짜"로 읽힌다.

    @Test fun `제목에서 스킴 없는 주소도 지운다`() {
        assertEquals(
            "긴급 계정 정지 안내 즉시 확인",
            SmsUrlExtractor.stripUrls("긴급 계정 정지 안내 kbstarr-login.xyz/verify 즉시 확인")
                .replace(Regex("\\s+"), " ").trim(),
        )
    }

    @Test fun `제목에서 링크를 지워도 문장부호는 남는다`() {
        assertEquals(
            "확인 . 감사합니다",
            SmsUrlExtractor.stripUrls("확인 http://a.tk/x. 감사합니다")
                .replace(Regex("\\s+"), " ").trim(),
        )
    }

    @Test fun `링크가 없으면 본문이 그대로 남는다`() {
        val body = "어머니 오늘 저녁에 들를게요. 반찬 뭐 사갈까요?"
        assertEquals(body, SmsUrlExtractor.stripUrls(body))
    }
}
