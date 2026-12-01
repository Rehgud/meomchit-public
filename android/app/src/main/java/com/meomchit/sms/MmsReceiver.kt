package com.meomchit.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import android.provider.Telephony
import android.util.Log
import com.meomchit.ServiceLocator
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 장문 문자(LMS)·MMS 의 입구 — "받을 문자가 있다"는 통신사 알림(WAP push)이 오면 여기로 들어온다.
 *
 * 이 알림에는 **본문이 없다.** 본문은 기본 문자 앱이 통신사 서버에서 내려받아 보관함에 넣고, 우리는 그것을
 * 기다렸다가 읽는다([MmsInbox] — 왜 직접 내려받지 않는지도 거기 있다). 그래서 이 리시버가 하는 일은
 * "보관함을 볼 때가 됐다"고 알리는 것뿐이다. 시스템은 기본 문자 앱에 먼저 알리고(그 앱의 리시버가 끝나면) 곧바로
 * 우리에게 알린다 — 불릴 때는 문자 앱이 막 내려받기를 시작한 참이다.
 *
 * [SmsReceiver] 와 같은 틀이다(정적 선언 · `goAsync()` · 벽시계 한도 · 예외는 삼킨다). 다른 점은 시간을 쓰는 곳이
 * 둘이라는 것이다: **본문이 보관함에 들어오기를 기다리는 시간**과 **검사하는 시간**이 한 한도([RECEIVER_BUDGET_MS])
 * 안에 같이 들어간다. 기다린 만큼 검사 예산이 줄고, 모자라면 파이프라인이 서버 없이 판정해 저장한 뒤 앱을 열 때
 * 다시 묻는다.
 *
 * ## 오래 붙잡으면 안 된다
 *
 * 이 브로드캐스트는 순서가 있다. 우리가 끝낼 때까지 시스템은 **그다음 문자를 누구에게도 배달하지 않는다** — 기본 문자
 * 앱에도(에뮬레이터 실측: 연달아 온 둘째 문자가 첫째를 붙잡은 2.7초만큼 늦게 문자 앱에 갔다). [SmsReceiver] 도 같다.
 * 그래서 본문을 읽는 즉시 넘기고, 받을 문자가 아닌 통지는 기다리지 않고 끝내며, [WAIT_MS] 안에 본문이 안 오면 놓아 준다.
 * 놓아 준 문자는 본문이 실제로 보관함에 들어올 때 [MmsWatchJob] 이 검사한다.
 */
class MmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_RECEIVED_ACTION) return
        // 보호자 휴대폰은 문자를 검사하지 않는다([SmsReceiver] 와 같은 자리에서 가른다).
        if (com.meomchit.policy.AppRole.isGuardian) return

        // 같은 통로로 "보낸 MMS 가 전달됐다·읽혔다"는 통지도 온다. 그건 기다려도 받을 문자가 없다.
        // 종류를 확실히 읽었을 때만 거르고, 모르겠으면 보관함을 본다.
        val pdu = intent.getByteArrayExtra("data")
        if (pdu != null && pdu.size >= 2 && pdu[0] == MESSAGE_TYPE && pdu[1] != NOTIFICATION_IND) {
            Log.i(TAG, "MMS 통지(종류 ${pdu[1].toInt() and 0xFF}) — 받을 문자가 아니다")
            return
        }

        // 이 알림 때문에 프로세스가 막 떴으면 그 시간만큼 한도를 줄인다. Android 13 까지는 시스템의 10초가 프로세스를
        // 띄우기 전부터 흐른다(14 부터는 뜬 뒤부터 — 그 기기에서는 조금 손해 볼 뿐이다).
        val sinceStart = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        val budget = RECEIVER_BUDGET_MS - (sinceStart.takeIf { it in 0 until COLD_START_WINDOW_MS } ?: 0)

        Log.i(TAG, "장문 문자 도착 알림 — 보관함에 본문이 들어오기를 기다린다")
        val pending = goAsync()
        ServiceLocator.scanScope.launch {
            try {
                val finished = withTimeoutOrNull(budget) {
                    ServiceLocator.mmsInbox.drain(waitMs = WAIT_MS, budgetMs = budget - SAVE_SLACK_MS, lockWaitMs = LOCK_WAIT_MS)
                }
                if (finished == null) Log.e(TAG, "장문 문자 처리가 ${budget}ms 를 넘겼다 (검사가 끝나지 않은 문자는 다음에 다시 본다)")
            } catch (t: Throwable) {
                Log.e(TAG, "장문 문자 처리 중 예외 — 문자 수신 경로를 막지 않고 넘어간다", t)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "Meomchit"

        /** [SmsReceiver] 와 같은 값 — 시스템 한도(10초)보다 안쪽. */
        const val RECEIVER_BUDGET_MS = 9_500L

        /** 서버를 기다리는 구간이 끝난 뒤 저장·알림에 남겨 두는 시간. [SmsReceiver] 의 8초 → 9.5초 사이와 같은 여유다. */
        const val SAVE_SLACK_MS = 1_500L

        /** 본문이 보관함에 들어오기를 기다리는 시간. 폴드 실측은 보낸 지 2초 뒤 도착이었다(2026-10-13, 세 통). */
        const val WAIT_MS = 6_000L

        /** 앱을 열 때나 보관함 감시가 먼저 검사하는 중이면 이만큼만 기다리고 놓는다([MmsInbox.drain]). */
        const val LOCK_WAIT_MS = 2_000L

        /** 프로세스가 뜬 지 이보다 얼마 안 됐으면 이 알림이 띄운 것으로 본다. */
        const val COLD_START_WINDOW_MS = 5_000L

        /**
         * MMS 규격(OMA MMS Encapsulation 7절): 첫 헤더는 늘 메시지 종류(`X-Mms-Message-Type`, 0x8C)이고 "받을 문자가 있다"는
         * `m-notification-ind`(0x82)다. 플랫폼의 MmsService 도 PDU 의 종류를 이 두 바이트로 읽는다.
         */
        const val MESSAGE_TYPE = 0x8C.toByte()
        const val NOTIFICATION_IND = 0x82.toByte()
    }
}
