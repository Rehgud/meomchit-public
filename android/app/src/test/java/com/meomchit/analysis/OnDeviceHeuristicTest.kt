package com.meomchit.analysis

import com.meomchit.analysis.model.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 온디바이스 1차 판정의 **오탐 경계**를 잠근다.
 *
 * 이 규칙들은 팀 코퍼스(`ml/data/collected/dataset_20260824.csv`, 정상 5,514 · 스미싱 170)로
 * 골랐다. 서버 `url_pattern.py` 이식본은 정상 문자의 15.4%에 경고를 띄웠고, 지금 규칙은
 * 0.02%(1건)다. 아래 "경고하면 안 되는 것" 테스트들이 그 15.4%를 만들었던 실제 케이스다 —
 * 규칙을 늘릴 때 여기가 깨지면 그 규칙은 넣으면 안 되는 것이다.
 */
class OnDeviceHeuristicTest {

    private fun judge(url: String, body: String? = null, whitelisted: Boolean = false) =
        OnDeviceHeuristic.judge(url, body, whitelisted)

    // ── 잡아야 하는 것 ───────────────────────────────────────

    @Test fun `시연 대본 - 무료 TLD + 은행 사칭은 위험`() {
        val r = judge("http://kbstarr-security.tk/login", "[Web발신] 국민지원금 신청 안내입니다. 대상자 확인")
        assertEquals(RiskLevel.DANGER, r.riskLevel)
        assertEquals(2, r.reasons.size)
    }

    @Test fun `무료 TLD 단독은 주의`() {
        assertEquals(RiskLevel.WARNING, judge("http://some-promo.tk/a").riskLevel)
    }

    @Test fun `IP 직접 접속은 주의 이상`() {
        val r = judge("http://192.168.10.20/login")
        assertTrue(r.riskLevel != RiskLevel.SAFE)
    }

    @Test fun `퍼니코드 주소`() {
        assertTrue(judge("http://xn--80ak6aa92e.com/a").riskLevel != RiskLevel.SAFE)
    }

    @Test fun `골뱅이 위장`() {
        assertTrue(judge("http://kbstar.com@evil-host.example/a").riskLevel != RiskLevel.SAFE)
    }

    @Test fun `후행 점이 붙어도 호스트를 같게 본다`() {
        assertEquals("kbstar.com", OnDeviceHeuristic.hostOf("http://kbstar.com./x"))
    }

    // ── 경고하면 안 되는 것 (코퍼스에서 실제로 오탐이던 것들) ──

    @Test fun `공식 은행_쇼핑 도메인은 사칭이 아니다`() {
        // 브랜드당 공식 도메인을 하나만 알던 시절 전부 '사칭'으로 잡혔던 실제 주소들
        for (u in listOf(
            "https://naver.me/xAbCd",
            "https://hanabank.me/abc",
            "https://coupa.ng/xyz",
            "https://tossbank.com/event",
            "https://share.coupangeats.com/abc",
            "https://kakaobank.io/a",
            "https://www.kbcard.com/notice",
        )) {
            assertEquals("오탐: $u", RiskLevel.SAFE, judge(u).riskLevel)
        }
    }

    @Test fun `쿠팡이츠는 쿠팡 타이포가 아니다`() {
        // 편집거리 규칙(coupangeats ↔ coupang)이 만들던 오탐 35건의 원인
        assertEquals(RiskLevel.SAFE, judge("https://coupangeats.com/promo", "(광고) [쿠팡이츠] 쿠폰").riskLevel)
    }

    @Test fun `단축 URL 자체는 경고 사유가 아니다`() {
        // 정상 문자의 12.2%(666건)가 단축 URL 을 쓴다. 위험 신호로 쓸 수 없다.
        for (u in listOf("http://bit.ly/abc", "http://vo.la/abc", "http://me2.kr/abc")) {
            assertEquals("오탐: $u", RiskLevel.SAFE, judge(u).riskLevel)
        }
    }

    @Test fun `긴 URL 자체는 경고 사유가 아니다`() {
        val long = "https://event.example.com/" + "a".repeat(120)
        assertEquals(RiskLevel.SAFE, judge(long).riskLevel)
    }

    @Test fun `본문 키워드만으로는 경고하지 않는다`() {
        // URL 신호가 0인데 본문 점수만으로 30점을 넘겨 **근거 없는 경고**가 뜨던 버그.
        // 코퍼스에서 정상 문자 67건이 이렇게 걸렸다.
        val body = "긴급 안내드립니다. 계정이 정지되어 본인인증이 필요합니다. 즉시 확인해 주세요."
        val r = judge("https://www.shinhancard.com/notice", body)
        assertEquals(RiskLevel.SAFE, r.riskLevel)
        assertTrue(r.reasons.isEmpty())
    }

    @Test fun `경고에는 반드시 근거 문장이 붙는다`() {
        for (u in listOf("http://some-promo.tk/a", "http://192.168.0.1/a", "http://a-b-c-d.example.com/x")) {
            val r = judge(u, "긴급 계정 정지 본인인증")
            if (r.riskLevel != RiskLevel.SAFE) {
                assertTrue("근거 없는 경고: $u", r.reasons.isNotEmpty())
            }
        }
    }

    @Test fun `화이트리스트 호스트는 경고하지 않는다`() {
        val r = judge("http://weird-name.tk/a", "긴급 계정 정지", whitelisted = true)
        assertEquals(RiskLevel.SAFE, r.riskLevel)
        assertTrue(r.reasons.isEmpty())
    }

    @Test fun `등록도메인은 한국 2단계 도메인을 안다`() {
        assertEquals("naver.co.kr", OnDeviceHeuristic.registeredDomain("x.naver.co.kr"))
        assertEquals("kbstar.com", OnDeviceHeuristic.registeredDomain("sub.kbstar.com"))
    }
}
