package com.meomchit.policy

import android.util.Log
import com.meomchit.network.api.CoreApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 서버 정책을 받아 [PolicyCache] 에 밀어 넣는다.
 *
 * 이게 ②단계에서 **눈에 보이는 유일한 변화**다 — 지금까지 링크 차단 목록은
 * ServiceLocator 에 하드코딩돼 있었는데, 이제 `GET /v1/policy/{childId}` 응답에서 온다.
 * mock 을 쓰든 실서버를 쓰든 앱 코드는 같다.
 *
 * **실패해도 캐시를 비우지 않는다.** 시연 서버는 팀장 노트북 + 폰 핫스팟이라
 * (FEASIBILITY 4절) 네트워크가 끊기는 일이 실제로 일어난다. 그때 마지막으로 받은 정책이
 * 사라지면 보호자가 차단해둔 링크가 다시 열린다 — 머니샷이 무대에서 깨지는 경로다.
 * 그래서 갱신 실패는 로그만 남기고 기존 캐시를 유지한다.
 *
 * ⑥단계에서 Room 영속화와 FCM `POLICY_UPDATE` 수신이 여기에 붙는다.
 */
class PolicyRepository(
    private val coreApi: CoreApi,
    private val cache: PolicyCache,
) {

    @Volatile
    var lastSyncOk: Boolean? = null
        private set

    suspend fun sync(childId: String) {
        runCatching { coreApi.getPolicy(childId) }
            .onSuccess { p ->
                cache.replace(
                    blocked = p.blockedDomains.toSet(),
                    whitelist = p.whitelistDomains.toSet(),
                    blockedAt = p.updatedAt,
                    guardian = cache.guardianName,
                )
                lastSyncOk = true
                Log.i(TAG, "정책 동기화 성공 — 차단 ${p.blockedDomains.size}건 / 허용 ${p.whitelistDomains.size}건")
            }
            .onFailure {
                lastSyncOk = false
                // 캐시는 그대로 둔다. 비우면 차단이 풀린다.
                Log.w(TAG, "정책 동기화 실패 — 기존 캐시를 유지한다: ${it.message}")
            }
    }

    /**
     * 푸시(POLICY_UPDATE)가 실어 온 목록을 **먼저** 캐시에 더한다(⑤). 푸시는 트리거이고 진실은 GET 이지만,
     * 서버에 못 닿는 순간에도 방금 받은 차단은 서야 한다. 화이트리스트는 건드리지 않는다.
     */
    fun applyPush(blockedDomains: List<String>, blockedSenders: List<String>) {
        if (blockedDomains.isEmpty() && blockedSenders.isEmpty()) return
        cache.replace(
            blocked = cache.blocked + blockedDomains,
            whitelist = cache.whitelist,
            blockedAt = java.time.Instant.now().toString(),
            guardian = cache.guardianName,
        )
        Log.i(TAG, "푸시 정책 적용 — 차단 +${blockedDomains.size}건 (총 ${cache.blocked.size})")
    }

    fun syncInBackground(childId: String) {
        CoroutineScope(Dispatchers.IO).launch { sync(childId) }
    }

    private companion object {
        const val TAG = "Meomchit"
    }
}
