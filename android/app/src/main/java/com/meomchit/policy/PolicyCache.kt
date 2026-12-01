package com.meomchit.policy

import android.util.Log
import com.meomchit.analysis.model.LocalVerdict

/**
 * 링크 탭 시점에 **동기로** 조회되는 정책 캐시.
 *
 * 왜 Room 을 직접 읽지 않나: LinkGuardActivity 는 Theme.NoDisplay 라 onResume 전에
 * finish() 해야 한다. 거기서 디스크 I/O 를 하면 메인스레드 위반이거나 크래시가 된다.
 * 그래서 앱 프로세스 시작 시 Room 의 정책 테이블을 여기로 한 번 올려놓고,
 * 탭 시점에는 메모리만 본다. (①단계에서는 Room 연결 전이라 데모 값으로 채운다.)
 *
 * ⑥단계에서 PolicyRepository 가 Room + POLICY_UPDATE 푸시로 이 캐시를 갱신한다.
 *
 * ## 정규화는 한 함수에서만 한다
 *
 * ③에서 발견: 호스트에서만 `www.` 를 떼고 **규칙에서는 안 떼고 있었다.** 그래서 서버가
 * `www.evil.tk` 를 차단 규칙으로 내려보내면 그 규칙은 어떤 호스트와도 영원히 안 맞았다.
 * 같은 이유로 후행 점(`kbstar.com.`)도 규칙·호스트 양쪽에서 떼야 한다 — 브라우저는
 * `http://kbstar.com./x` 를 정상 접속시키는데 차단 목록은 그냥 통과한다.
 * 그래서 [normalize] 하나를 규칙과 호스트가 **같이** 쓴다.
 */
class PolicyCache {

    @Volatile private var blockedDomains: Set<String> = emptySet()
    @Volatile private var whitelistDomains: Set<String> = emptySet()
    @Volatile private var blockedAtIsoValue: String? = null
    @Volatile private var byGuardian: String? = null

    /** 페어링에서 오는 값. 정책 응답에는 없으므로 갱신 시 유실되지 않게 따로 읽을 수 있게 둔다. */
    val guardianName: String? get() = byGuardian

    /** 지금 캐시(정규화된 값). 푸시로 받은 목록을 **더할** 때 기존 것을 잃지 않기 위해 읽는다. */
    val blocked: Set<String> get() = blockedDomains
    val whitelist: Set<String> get() = whitelistDomains
    val blockedAtIso: String? get() = blockedAtIsoValue

    /** 캐시가 바뀔 때마다 불린다 — ⑥ 영속(PolicyStore.save). ServiceLocator 가 단다. */
    @Volatile var onChanged: ((PolicyCache) -> Unit)? = null

    /** ⑥단계에서 GET /v1/policy 응답 또는 Room 스냅샷으로 교체된다. */
    fun replace(blocked: Set<String>, whitelist: Set<String>, blockedAt: String?, guardian: String?) {
        blockedDomains = sanitize(blocked, "차단")
        whitelistDomains = sanitize(whitelist, "허용")
        blockedAtIsoValue = blockedAt
        byGuardian = guardian
        onChanged?.invoke(this)
    }

    /**
     * 호스트가 차단 목록에 있으면 Blocked, 아니면 PassThrough.
     * 서브도메인도 막는다 — `kbstarr-security.tk` 를 차단하면 `login.kbstarr-security.tk` 도 막힌다.
     */
    fun judge(host: String?): LocalVerdict {
        val h = normalize(host) ?: return LocalVerdict.PassThrough
        if (matches(whitelistDomains, h)) return LocalVerdict.PassThrough
        val hit = blockedDomains.firstOrNull { h == it || h.endsWith(".$it") }
            ?: return LocalVerdict.PassThrough
        return LocalVerdict.Blocked(reason = hit, blockedAtIso = blockedAtIsoValue, byGuardian = byGuardian)
    }

    /**
     * 화이트리스트 히트인가. [judge] 는 여기서도 PassThrough 를 돌려주므로 구분이 안 된다.
     *
     * 문자 검사(③)는 이 값을 **서버를 건너뛰는 근거로 쓰지 않는다** — 코퍼스의 스미싱이
     * `naver.com`·`kakao.com` 위에 올라온다(ScanPipeline 주석). 온디바이스 판정이
     * 평소 쓰던 곳을 헛짚지 않게 하는 억제기로만 쓴다.
     */
    fun isWhitelisted(host: String?): Boolean {
        val h = normalize(host) ?: return false
        return matches(whitelistDomains, h)
    }

    private fun normalize(host: String?): String? =
        host?.lowercase()?.trim()?.trimEnd('.')?.removePrefix("www.")?.takeIf { it.isNotBlank() }

    private fun matches(rules: Set<String>, host: String): Boolean =
        rules.any { host == it || host.endsWith(".$it") }

    /**
     * 서버가 보낸 규칙을 그대로 믿지 않는다.
     *
     * `endsWith(".$rule")` 규칙 하나가 사용자 폰의 링크를 통째로 막을 수 있다. 서버의
     * `registered_domain()` 이 공개 접미사(`co.kr` 등)를 등록도메인으로 돌려주는 순간
     * `co.kr` 이 규칙으로 내려오고, 그러면 **`.co.kr` 도메인 전체가 차단된다.**
     * 앱은 그런 규칙을 버리고 로그를 남긴다. 서버 쪽 수정은 미르에게 (API_CONTRACT 9절).
     */
    private fun sanitize(rules: Set<String>, kind: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (raw in rules) {
            val r = normalize(raw) ?: continue
            if (r.count { it == '.' } < 1 || r in PUBLIC_SUFFIXES) {
                Log.w(TAG, "$kind 규칙을 버렸다 — 너무 넓다: '$raw'")
                continue
            }
            out += r
        }
        return out
    }

    private companion object {
        const val TAG = "Meomchit"

        /** 이게 규칙으로 오면 그 아래 전부를 막는다는 뜻이 된다. 실수든 버그든 받지 않는다. */
        val PUBLIC_SUFFIXES = setOf(
            "co.kr", "or.kr", "go.kr", "ne.kr", "re.kr", "pe.kr",
            "ac.kr", "hs.kr", "ms.kr", "es.kr", "sc.kr", "kg.kr",
            "co.jp", "co.uk", "gov.uk", "com.cn", "com.au", "com.br",
        )
    }
}
