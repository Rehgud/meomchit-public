package com.meomchit.push

import android.util.Log
import com.meomchit.guardian.GuardianAlertRepository
import com.meomchit.notify.GuardianNotifier
import com.meomchit.policy.AppRole
import com.meomchit.policy.PolicyRepository
import com.meomchit.policy.Role
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 푸시 **수신 진입점 하나.** adb 리시버·개발용 띠·FCM 서비스([FcmService])가 전부 여기로 온다.
 *
 * - 역할로 라우팅한다. 보호자에게만 [PushMessage.DangerDetected], 자녀에게만 [PushMessage.PolicyUpdate].
 *   불일치는 로그만 남기고 버린다 — 한 기기로 양쪽을 시험하다 역할을 안 바꿨을 때 자녀 휴대폰에
 *   "○○ 님 휴대폰에…" 알림이 뜨면 안 된다.
 * - **suspend 이고 끝까지 기다린다.** FCM 서비스는 10초 예산이고 그 안에 정책 동기화가 끝나야 한다.
 *   버려지는 스코프에 던지면 서비스가 끝나며 프로세스가 죽을 때 동기화가 중간에 끊긴다.
 */
class PushInbox(
    private val alerts: GuardianAlertRepository,
    private val guardianNotifier: GuardianNotifier,
    private val policyRepository: PolicyRepository,
    private val myChildId: String,
) {

    /**
     * 입구(FCM 서비스·adb 리시버·개발용 띠)가 부르는 것. 시간 예산과 실패 처리를 한 곳에 둔다 — 셋이 따로 두면 시험하는
     * 길(adb)과 실제 길(FCM)이 어긋난다(2026-09-27 코드리뷰). FCM 서비스는 약 10초 안에 끝나야 한다.
     */
    suspend fun handleWithinBudget(data: Map<String, String>, via: String) {
        try {
            withTimeoutOrNull(BUDGET_MS) { handle(data, via) }
                ?: Log.w(TAG, "푸시 처리가 ${BUDGET_MS}ms 안에 끝나지 않았다 via=$via")
        } catch (t: Throwable) {
            Log.e(TAG, "푸시 처리 실패 via=$via", t)
        }
    }

    suspend fun handle(data: Map<String, String>, via: String) {
        val msg = PushMessage.parse(data)
        val role = AppRole.current
        Log.i(TAG, "푸시 수신 via=$via type=${data["type"]} role=$role")
        when (msg) {
            is PushMessage.DangerDetected -> {
                if (role != Role.GUARDIAN) {
                    Log.w(TAG, "  DANGER_DETECTED 인데 보호자 휴대폰이 아니다 — 무시")
                    return
                }
                val stored = alerts.receive(msg)
                if (stored == null) {
                    Log.i(TAG, "  이미 받은 알림 eventId=${msg.eventId} — 다시 울리지 않는다")
                    return
                }
                guardianNotifier.notifyAlert(stored)
                Log.i(TAG, "  알림 저장·표시 eventId=${stored.eventId} ${stored.riskLevel}")
            }
            is PushMessage.PolicyUpdate -> {
                if (role != Role.CHILD) {
                    Log.w(TAG, "  POLICY_UPDATE 인데 자녀 휴대폰이 아니다 — 무시")
                    return
                }
                // 푸시는 트리거이고 진실은 GET 이다(계약 8-2). 단 목록을 통째로 싣고 오므로 먼저 적용해
                // 서버에 못 닿아도 차단이 즉시 선다 — 그 뒤 sync 로 대조한다.
                policyRepository.applyPush(msg.blockedDomains, msg.blockedSenders)
                policyRepository.sync(myChildId)
                Log.i(TAG, "  정책 적용 차단 ${msg.blockedDomains.size}건 → 동기화 ${policyRepository.lastSyncOk}")
            }
            is PushMessage.Unknown -> Log.w(TAG, "  모르는 푸시 type=${msg.type} — 무시")
        }
    }

    private companion object {
        const val TAG = "MeomchitPush"
        const val BUDGET_MS = 8_000L
    }
}
