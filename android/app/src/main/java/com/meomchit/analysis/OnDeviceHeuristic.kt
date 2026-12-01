package com.meomchit.analysis

import com.meomchit.analysis.model.RiskLevel

/**
 * 네트워크 없이 돌아가는 1차 판정.
 *
 * **이건 서버 판정의 축소판이 아니라 서버가 없을 때의 안전망이다.**
 * 시연 서버는 팀장 노트북 + 폰 핫스팟이고(FEASIBILITY 4절), 심사장에서 끊기는 일이
 * 실제로 일어난다. APP_UX_SPEC 5절이 그때 "온디바이스 1차 판정만으로 경고"까지는
 * 가야 한다고 못박았다 — 그 판정을 여기서 낸다.
 *
 * ## 규칙은 팀 코퍼스로 골랐다. 서버 코드를 옮긴 게 아니다
 *
 * 처음엔 서버 `url_pattern.py`(지금 `server2/app/analysis/url_pattern.py`)를 그대로 코틀린으로 옮겼다.
 * 그걸 `ml/data/collected/dataset_20260824.csv`(정상 5,514 · 스미싱 170)에 돌려 보니:
 *
 * | | 정상 문자에 경고 | 스미싱 탐지(DANGER) |
 * |---|---|---|
 * | 서버 규칙 이식본 | **15.4% (848건)** | **0건 / 170** |
 * | 지금 이 파일 | **0.02% (1건)** | 0건 / 170 |
 *
 * 오탐만 얻고 탐지는 못 얻는 교환이었다. 원인은 셋이었다.
 *
 * 1. **단축 URL 가산** — 정상 문자의 12.2%(666건)가 단축 URL 을 쓴다. 위험 신호가 아니다.
 *    (스미싱이 쓰는 `me2.kr`·`vvd.bz`·`t.ly` 는 서버 목록에 있지도 않다.)
 * 2. **브랜드 사칭 규칙이 공식 도메인을 때렸다** — `_BRANDS` 가 브랜드당 공식 도메인을
 *    딱 하나만 알아서 `naver.me`·`hanabank.me`·`coupa.ng`·`tossbank.com` 이 전부 사칭이 됐다.
 *    하필 고령 사용자가 제일 많이 받는 은행·쇼핑 문자들이다.
 * 3. **편집거리 타이포스쿼팅** — 정밀도 2.8%(오탐 35 : 적중 1). `coupangeats` 가 `coupang`
 *    과 가까워서 쿠팡이츠 광고가 전부 걸렸다.
 *
 * 그래서 **정상 5,514건에서 오탐이 0건인 규칙만** 남겼다(IP · 의심 TLD · 퍼니코드 ·
 * 하이픈 과다 · `@` 위장 · 사칭[허용 도메인 집합 기준]). 실패 비용이 비대칭이라 그렇다 —
 * 놓치면 한 건을 놓치지만, 오탐은 고령 사용자가 정상 문자마다 경고를 받는 것이고
 * 그러면 앱을 지운다. 그때는 진짜 스미싱도 못 막는다.
 *
 * ## 정직하게 적어 둘 것: 이 판정은 코퍼스의 스미싱을 한 건도 못 잡는다
 *
 * 코퍼스의 스미싱 링크 상위는 `t.me`·`naver.com`·`kakao.com`·`band.us`·단축 URL 이다 —
 * **도메인만 봐서는 정상과 구분되지 않고**, 리디렉션을 펼치고 착지 페이지를 봐야 알 수 있다.
 * 그건 서버2(`/v1/analyze`)의 일이다. 여기가 잡는 것은 `kbstarr-security.tk` 처럼
 * **주소 자체가 이미 이상한 것**뿐이고, 그게 이 안전망의 정직한 범위다.
 * 서버가 없으면 탐지력이 크게 떨어진다는 사실을 화면도 그렇게 말해야 한다
 * ("지금은 이 휴대폰에서만 검사하고 있어요").
 */
object OnDeviceHeuristic {

    data class Result(
        val riskLevel: RiskLevel,
        val score: Double,
        val reasons: List<String>,
    ) {
        /** 온디바이스에서 아무 신호도 못 찾았다. "안전하다"가 **아니다.** */
        val foundNothing: Boolean get() = riskLevel == RiskLevel.SAFE
    }

    // 점수는 0~100 정수로 쌓고 마지막에 0.0~1.0 으로 환산한다(API_CONTRACT 0절 score 규약).
    private const val DANGER_AT = 60
    private const val WARNING_AT = 30

    private val IP_HOST = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

    /** 무료·가입 즉시 발급되는 도메인. 정상 문자 5,514건에서 **한 건도 안 나왔다.** */
    private val SUSPICIOUS_TLD = listOf(
        ".tk", ".ml", ".ga", ".cf", ".gq", ".xyz", ".top",
        ".work", ".click", ".zip", ".mov", ".rest", ".cn",
    )

    /**
     * 브랜드 → **허용 등록도메인 집합**. 하나가 아니라 집합인 것이 핵심이다.
     * 계열사·공식 단축·마케팅 도메인이 빠지면 그 브랜드의 정상 문자가 전부 사칭이 된다.
     * 목록을 늘릴 때는 반드시 코퍼스로 오탐을 다시 재고 늘린다.
     */
    private val BRANDS = listOf(
        Brand("kbstar", setOf("kbstar.com", "kbcard.com", "kbfg.com", "kbstar.co.kr", "kbliv.com", "kbsec.com"), "국민은행"),
        Brand("shinhan", setOf("shinhan.com", "shinhancard.com", "shinhansec.com", "shinhanbank.com"), "신한은행"),
        Brand("wooribank", setOf("wooribank.com", "wooricard.com"), "우리은행"),
        Brand("hanabank", setOf("hanabank.com", "hanabank.me", "kebhana.com", "hanacard.com"), "하나은행"),
        Brand("nhbank", setOf("nhbank.com", "nonghyup.com", "nhqv.com"), "농협"),
        Brand("kakaobank", setOf("kakaobank.com", "kakaobank.io"), "카카오뱅크"),
        Brand("naver", setOf("naver.com", "naver.me", "navercorp.com", "naver.net"), "네이버"),
        Brand("kakao", setOf("kakao.com", "kakaocorp.com", "kakaopay.com", "kakaomobility.com", "openkakao.io"), "카카오"),
        Brand("coupang", setOf("coupang.com", "coupa.ng", "coupangeats.com", "coupangpay.com"), "쿠팡"),
        Brand("toss", setOf("toss.im", "tossbank.com", "tosspayments.com", "toss.me"), "토스"),
        Brand("cjlogistics", setOf("cjlogistics.com", "cj.net"), "CJ대한통운"),
        Brand("epost", setOf("epost.go.kr", "epost.kr"), "우체국"),
    )

    private data class Brand(val token: String, val official: Set<String>, val korean: String)

    /** keyword_filter.py `CATEGORIES` 와 같은 목록·가중치. 흔한 단어("확인","지금")는 일부러 뺐다. */
    private val KEYWORDS = listOf(
        Category(
            "긴급/협박", listOf("긴급", "즉시", "서둘러", "당장", "마감", "만료", "마지막 기회"), 15,
            "급하게 서두르라고 재촉하는 문자예요.",
        ),
        Category(
            "유인/당첨", listOf("당첨", "무료", "공짜", "경품", "사은품", "지원금", "환급"), 15,
            "공짜나 당첨을 미끼로 쓰는 문자예요.",
        ),
        Category(
            "계정/보안", listOf("계정", "정지", "차단", "해지", "명의도용", "비밀번호", "본인인증"), 25,
            "계정이 잠겼다며 겁을 주는 문자예요.",
        ),
        Category(
            "금융", listOf("환불", "미납", "연체", "대출", "송금", "입금", "세금"), 20,
            "돈 문제로 불안하게 만드는 문자예요.",
        ),
        Category(
            "사칭",
            listOf(
                "국민은행", "신한", "우리은행", "하나은행", "농협", "카카오뱅크", "토스",
                "쿠팡", "관세청", "경찰", "검찰", "국세청", "건강보험", "법원", "택배",
            ),
            25,
            "은행이나 기관을 사칭하는 문자에서 자주 보이는 말투예요.",
        ),
    )

    /**
     * @param name 내부 분류명. **화면에 절대 내보내지 않는다.**
     * @param sentence 사용자에게 보일 문장. 분류명을 문장에 끼워 넣으면
     *   "문자 내용이 긴급/협박·계정/보안·사칭 수법과 비슷해요" 같은 것이 화면에 나간다
     *   (실제로 그렇게 나갔다 — APP_WRITING 2절 ⑦).
     */
    private data class Category(
        val name: String,
        val words: List<String>,
        val weight: Int,
        val sentence: String,
    )

    /**
     * @param url 정규화된 URL (스킴 포함). 본문은 이미 NFKC 정규화돼 있어야 한다.
     * @param smsBody 문자 본문. **URL 신호가 하나도 없으면 본문은 점수를 만들지 않는다.**
     * @param whitelisted 로컬 화이트리스트에 있는 호스트인가. true 면 경고하지 않는다 —
     *   평소 쓰던 곳에 대해 온디바이스가 헛짚는 것을 막는다.
     */
    fun judge(url: String, smsBody: String?, whitelisted: Boolean = false): Result {
        val host = hostOf(url) ?: return Result(RiskLevel.SAFE, 0.0, emptyList())
        if (whitelisted) return Result(RiskLevel.SAFE, 0.0, emptyList())

        val reasons = mutableListOf<String>()
        var score = 0

        if (IP_HOST.matches(host)) {
            score += 45
            reasons += "이름 없이 숫자로만 된 주소예요."
        }

        if (SUSPICIOUS_TLD.any { host.endsWith(it) }) {
            score += 35
            reasons += "누구나 공짜로 만들 수 있는 주소예요."
        }

        if (host.startsWith("xn--") || host.contains(".xn--")) {
            score += 30
            reasons += "글자 모양만 비슷하게 흉내 낸 주소일 수 있어요."
        }

        if (host.count { it == '-' } >= 3) {
            score += 25
            reasons += "진짜 주소처럼 보이려고 여러 단어를 이어 붙였어요."
        }

        if (authorityOf(url).contains('@')) {
            score += 45
            reasons += "주소 앞부분으로 진짜 주소를 가리고 있어요."
        }

        brandSignal(host, registeredDomain(host))?.let { (points, sentence) ->
            score += points
            reasons += sentence
        }

        // 본문은 **URL 신호를 키우는 역할만** 한다.
        //
        // 이 `if (reasons.isNotEmpty())` 가 없으면 본문 키워드만으로 30점이 넘어
        // **근거 문장이 한 줄도 없는 경고**가 뜬다. 코퍼스에서 정상 문자 67건이 그렇게 걸렸다.
        // 설명할 수 없는 경고는 띄우지 않는다.
        if (reasons.isNotEmpty()) {
            val (keywordScore, topCategory) = keywordScore(smsBody)
            // 여러 분류에 걸려도 **한 문장만** 쓴다. 나열하면 길어지고, 무엇보다
            // 사용자에게 필요한 건 분류 목록이 아니라 "어떤 수법인지" 하나다.
            if (keywordScore >= 40 && topCategory != null) reasons += topCategory.sentence
            score += (keywordScore * 0.3).toInt()
        }

        val level = when {
            score >= DANGER_AT -> RiskLevel.DANGER
            score >= WARNING_AT -> RiskLevel.WARNING
            else -> RiskLevel.SAFE      // = 못 찾았다. Result.foundNothing 참조.
        }
        return Result(level, (score.coerceIn(0, 100)) / 100.0, reasons.take(3))
    }

    /**
     * 사칭. 공식 도메인이면 신호가 아니라 **정상 근거**라 0점이다.
     *
     * 편집거리 타이포스쿼팅은 뺐다 — 코퍼스에서 정밀도 2.8%(오탐 35 : 적중 1)였다.
     * `coupangeats` 가 `coupang` 과 두 글자 차이라서 쿠팡이츠 광고가 전부 걸렸다.
     */
    private fun brandSignal(host: String, registered: String): Pair<Int, String>? {
        for (b in BRANDS) {
            if (host.contains(b.token)) {
                if (registered in b.official) return null      // 공식 주소. 통과.
                return 45 to "${b.korean} 공식 주소와 아주 비슷하게 흉내 냈어요."
            }
        }
        return null
    }

    /** @return (점수, **가장 세게 걸린 분류**). 분류는 문장 하나를 고르는 데만 쓴다. */
    private fun keywordScore(text: String?): Pair<Int, Category?> {
        if (text.isNullOrBlank()) return 0 to null
        var total = 0
        val hit = mutableListOf<Pair<Category, Int>>()
        for (c in KEYWORDS) {
            val matched = c.words.count { it in text }
            if (matched > 0) {
                val gained = c.weight * minOf(matched, 2)   // 카테고리당 최대 2개까지 가산
                total += gained
                hit += c to gained
            }
        }
        val names = hit.map { it.first.name }
        // 협박 + 계정/금융 = 전형적 스미싱 조합 (keyword_filter.py 와 동일)
        if ("긴급/협박" in names && ("계정/보안" in names || "금융" in names)) total += 15
        return minOf(total, 100) to hit.maxByOrNull { it.second }?.first
    }

    /** 한국 2단계 도메인(co.kr 등)까지 본다. url_utils.py `registered_domain` 과 같은 규칙. */
    fun registeredDomain(host: String): String {
        val parts = host.split(".")
        if (parts.size >= 3 && parts.takeLast(2).joinToString(".") in KR_2LD) {
            return parts.takeLast(3).joinToString(".")
        }
        return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host
    }

    private val KR_2LD = setOf(
        "co.kr", "or.kr", "go.kr", "ne.kr", "re.kr", "pe.kr",
        "ac.kr", "hs.kr", "ms.kr", "es.kr", "sc.kr", "kg.kr",
    )

    /**
     * `android.net.Uri` 를 쓰지 않고 직접 자른다.
     *
     * 이 함수에 들어오는 것은 [com.meomchit.sms.SmsUrlExtractor] 가 만든
     * `scheme://host[:port][/path]` 뿐이라 정규 파서가 필요 없고, **이 파일이 안드로이드
     * API 를 안 쓰게 되어 JVM 단위 테스트로 규칙을 검증할 수 있다.** 규칙의 오탐률이
     * 이 클래스의 존재 이유라, 테스트가 가능한 것이 파싱 엄밀함보다 중요하다.
     * (임의 URL 을 다루는 `LinkGuardActivity` 는 계속 `Uri.getHost()` 를 쓴다.)
     */
    fun hostOf(url: String): String? {
        val authority = authorityOf(url)
        val host = authority.substringAfterLast('@').substringBefore(':')
            .lowercase()
            .removePrefix("www.")
            .trimEnd('.')                 // 후행 점(FQDN) 표기: "kbstar.com." → "kbstar.com"
        return host.takeIf { it.isNotBlank() }
    }

    private fun authorityOf(url: String): String =
        url.substringAfter("//", url).substringBefore('/').substringBefore('?').substringBefore('#')
}
