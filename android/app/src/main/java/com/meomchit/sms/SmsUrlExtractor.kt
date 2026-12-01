package com.meomchit.sms

/**
 * 문자 본문에서 링크를 뽑아낸다. ③단계 파이프라인의 입구다.
 *
 * 서버에도 같은 일을 하는 코드가 있지만(`server2/app/analysis/url_utils.py`) 그대로 옮기지
 * 않았다. 서버는 **이미 URL 인 것**을 받아 파싱하고, 여기는 **한국어 문장 속에서 URL 을
 * 찾아내야** 한다. 실제 스미싱 문자에서 나오는 형태가 서버 정규식으로는 안 잡힌다:
 *
 * | 실제 문자 | 서버 정규식 `(?:https?://|www\.)` | 여기 |
 * |---|---|---|
 * | `[Web발신] 확인http://a.tk/b` | ✅ (`\b` 가 `인`↔`h` 경계를 인정) | ✅ |
 * | `주소불명 kbstarr-security.tk/login` | ❌ 스킴도 www 도 없다 | ✅ |
 * | `http://a.tk/b확인바랍니다` | ✅ 단 경로에 한글이 붙어 나온다 | ✅ 한글에서 끊는다 |
 * | `me2.do/xAbC` | ❌ | ✅ |
 *
 * **스킴 없는 주소를 받아들이는 대신 TLD 화이트리스트를 건다.** 아무 `단어.단어` 나
 * 받으면 "보고서.zip", "버전 1.5", "오후 2.30" 같은 문자열이 전부 링크가 되고,
 * 그 오탐은 고령 사용자에게 **정상 문자에 경고가 뜨는 것**으로 나타난다.
 * 우리 실패 비용은 비대칭이다 — 놓치면 한 건을 놓치지만, 오탐은 앱을 지우게 만든다.
 */
object SmsUrlExtractor {

    /** 한 문자에서 검사할 링크 상한. 스팸이 링크를 도배해도 서버를 도배하지 않는다. */
    const val MAX_URLS_PER_SMS = 3

    /**
     * 앞이 단어 문자면 매치하지 않는다 — `email@naver.com` 의 `naver.com`,
     * 이미 잡은 URL 안쪽의 호스트가 두 번 잡히는 것을 막는다.
     * 한글 바로 뒤(`확인http://...`)는 허용해야 하므로 한글은 이 집합에 넣지 않는다.
     */
    private val URL_RE = Regex(
        "(?<![A-Za-z0-9@._/\\-])" +
            "(https?://)?" +                          // 1: 스킴(선택)
            "((?:[A-Za-z0-9\\-_]+\\.)+[A-Za-z]{2,})" + // 2: 호스트
            "(:\\d{2,5})?" +                          // 3: 포트
            "(/[A-Za-z0-9\\-._~%!$&'()*+,;=:@/?#\\[\\]]*)?", // 4: 경로·쿼리 (ASCII 만 — 한글에서 끊긴다)
        RegexOption.IGNORE_CASE,
    )

    /** 끝에 붙어 오는 문장부호. `...를 확인하세요.` 의 마침표가 경로에 들어가면 안 된다. */
    private const val TRAILING = ".,!?;:)]}>'\"…·"

    /**
     * 스킴이 없을 때만 요구하는 TLD 목록.
     *
     * "전 세계 TLD 를 다 넣자"가 아니라 **한국 문자에서 실제로 오는 것**만 넣는다.
     * 목록에 없는 TLD 는 `http://` 가 붙어 있을 때만 링크로 본다.
     */
    private val BARE_TLDS = setOf(
        // 일반
        "com", "net", "org", "info", "biz", "co", "io", "me", "cc", "tv", "app", "site",
        "online", "shop", "store", "link", "page", "live", "vip", "asia", "pro",
        // 한국
        "kr",
        // 무료·저신뢰 (url_pattern.py 의 _SUSPICIOUS_TLD 와 같은 집합)
        "tk", "ml", "ga", "cf", "gq", "xyz", "top", "work", "click", "zip", "mov",
        "rest", "cn", "ru", "su", "icu", "buzz", "fit", "help", "life",
        // 단축 URL 서비스가 쓰는 국가 TLD
        "ly", "do", "gl", "la", "ge", "gd", "am", "to", "im", "at", "st", "sh",
    )

    /**
     * 스킴이 없고 경로도 없을 때 링크로 보지 않을 꼬리.
     * `.zip` · `.mov` 는 실제 TLD 이면서 동시에 가장 흔한 파일 확장자다 —
     * "보고서.zip 확인해줘" 를 위험 링크로 판정하는 것이 이 목록이 없을 때 나는 사고다.
     */
    private val FILE_LIKE_TLDS = setOf("zip", "mov")

    /** 본문에서 링크 하나가 차지한 자리와, 정규화한 값. */
    private data class Hit(val start: Int, val endExclusive: Int, val normalized: String)

    /**
     * @return 정규화된 URL 목록(중복 제거, 등장 순서 유지, 최대 [MAX_URLS_PER_SMS] 개).
     *   스킴이 없으면 `http://` 를 붙인다 — 문자 앱이 링크를 만들 때와 같은 동작이고,
     *   `https://` 로 올려 붙이면 "평문 로그인"(METADATA_SCOPE M2) 신호가 사라진다.
     */
    fun extract(text: String?): List<String> {
        val out = LinkedHashSet<String>()
        for (h in hits(text)) {
            out += h.normalized
            if (out.size >= MAX_URLS_PER_SMS) break
        }
        return out.toList()
    }

    /**
     * 본문에서 링크를 지운 나머지. 홈 목록의 제목처럼 **사람에게 보여줄 문장**을 만들 때 쓴다.
     *
     * [extract] 와 **같은 판정**을 쓰는 것이 이 함수의 존재 이유다. 화면 쪽에서 따로
     * `https?://\S+` 로 지웠더니 스킴 없는 주소(`kbstarr-login.xyz/verify`)가 제목에
     * 그대로 남았다 — APP_UX_SPEC 4절이 금지한 바로 그 화면이다
     * ("kbstar 가 보이니 진짜"로 읽힌다). 규칙이 둘이면 언젠가 갈라진다.
     */
    fun stripUrls(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val sb = StringBuilder()
        var cursor = 0
        for (h in hits(text)) {
            sb.append(text, cursor, h.start).append(' ')
            cursor = h.endExclusive
        }
        sb.append(text, cursor, text.length)
        return sb.toString()
    }

    private fun hits(text: String?): List<Hit> {
        if (text.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Hit>()
        for (m in URL_RE.findAll(text)) {
            val scheme = m.groupValues[1]
            val host = m.groupValues[2]
            val port = m.groupValues[3]
            val rawPath = m.groupValues[4]
            var path = rawPath.trimEnd { it in TRAILING }

            if (scheme.isEmpty()) {
                val tld = host.substringAfterLast('.').lowercase()
                if (tld !in BARE_TLDS) continue
                if (path.isEmpty() && tld in FILE_LIKE_TLDS) continue
            }
            // 경로가 "/" 하나만 남으면 버린다 — 호스트만으로 판정이 같다.
            val trimmedTail = rawPath.length - path.length
            if (path == "/") path = ""

            out += Hit(
                start = m.range.first,
                // 잘라낸 문장부호는 링크가 아니므로 본문에 그대로 남긴다.
                endExclusive = m.range.last + 1 - trimmedTail,
                normalized = (scheme.ifEmpty { "http://" }).lowercase() + host.lowercase() + port + path,
            )
        }
        return out
    }
}
