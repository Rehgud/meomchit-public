package com.meomchit.policy

import android.content.Context

/**
 * ⑥ — 정책 캐시의 영속. 보호자가 차단한 도메인이 **앱이 죽었다 살아나도** 남아 있게 한다.
 *
 * ⑤까지 캐시는 메모리뿐이라 프로세스 재시작 → 씨앗값 → 서버 동기화 순서로 다시 채워졌고, 그 사이에
 * 푸시로 받은 차단은 사라졌다. 시연 서버(노트북+핫스팟)가 끊긴 채 앱이 재시작되면 보호자의 차단이 풀린다 —
 * 머니샷이 무대에서 깨지는 경로다. 값 몇 개라 Room 이 아니라 SharedPreferences 다(역할·글자 크기와 같은 꼴).
 *
 * 저장 시점은 [PolicyCache.replace] 마다(훅). 읽는 시점은 `ServiceLocator.init` — 씨앗값 다음, 동기화 전.
 */
class PolicyStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class Snapshot(val blocked: Set<String>, val whitelist: Set<String>, val blockedAt: String?, val guardian: String?)

    fun load(): Snapshot? {
        if (!prefs.contains(KEY_BLOCKED)) return null
        return Snapshot(
            blocked = prefs.getStringSet(KEY_BLOCKED, emptySet()).orEmpty().toSet(),
            whitelist = prefs.getStringSet(KEY_WHITELIST, emptySet()).orEmpty().toSet(),
            blockedAt = prefs.getString(KEY_BLOCKED_AT, null),
            guardian = prefs.getString(KEY_GUARDIAN, null),
        )
    }

    fun save(cache: PolicyCache) {
        prefs.edit()
            .putStringSet(KEY_BLOCKED, cache.blocked.toSet())
            .putStringSet(KEY_WHITELIST, cache.whitelist.toSet())
            .putString(KEY_BLOCKED_AT, cache.blockedAtIso)
            .putString(KEY_GUARDIAN, cache.guardianName)
            .apply()
    }

    private companion object {
        const val PREFS = "meomchit.policy"
        const val KEY_BLOCKED = "blocked"
        const val KEY_WHITELIST = "whitelist"
        const val KEY_BLOCKED_AT = "blockedAt"
        const val KEY_GUARDIAN = "guardian"
    }
}
