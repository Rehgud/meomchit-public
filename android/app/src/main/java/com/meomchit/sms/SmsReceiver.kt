package com.meomchit.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.meomchit.ServiceLocator
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * ③단계의 입구 — 문자가 도착하면 여기로 들어온다.
 *
 * ## 왜 매니페스트 선언 리시버인가
 *
 * 앱이 떠 있지 않아도 문자는 온다. 그래서 `registerReceiver` 로는 안 되고 매니페스트에
 * 박아야 한다. Android 8 이 암시적 브로드캐스트를 대부분 막았지만 `SMS_RECEIVED` 는
 * 예외 목록에 있어 **정적 선언 리시버가 계속 동작한다.** 근거는 문서가 아니라 기기 안의
 * `/system/etc/sysconfig/framework-sysconfig.xml` 의 `<allow-implicit-broadcast>` 항목이고,
 * AMS 가 그걸 읽어 브로드캐스트에 `FLAG_RECEIVER_INCLUDE_BACKGROUND` 를 붙인다.
 * (에뮬레이터에서 실측: 일반 브로드캐스트는 38개 리시버가 전부 "Background execution not
 * allowed" 로 SKIPPED 되는데 SMS_RECEIVED 는 통과한다.)
 *
 * 단, 앱이 `stopped` 상태(설치 직후 한 번도 실행 안 함 / 강제 종료됨)면 시스템이
 * 브로드캐스트 대상에서 제외한다. 로그도 안 남고 리시버 목록에 등장조차 하지 않는
 * **무성 실패**다. ①.5 에서 인텐트 해석에도 같은 규칙이 걸렸다 —
 * **설치 후 반드시 1회 실행**이 시연 체크리스트에 있는 이유가 이것이다.
 * 사용자가 설정에서 "강제 중지"를 한 번 누르면 보호가 조용히 꺼진 채 앱은 멀쩡해 보인다.
 *
 * ## 여기서 일을 오래 하면 안 된다
 *
 * `onReceive` 는 메인 스레드이고, `goAsync()` 를 써도 시간은 **10초**다 — 흔히 말하는
 * 60초가 아니다. `InboundSmsHandler` 가 SMS_RECEIVED 에 `FLAG_RECEIVER_FOREGROUND` 를
 * 붙이기 때문에 포그라운드 브로드캐스트 상수가 적용되고, 넘기면 `appNotResponding()` 이
 * 불려 진짜 ANR 이 뜬다. 디버거가 붙어 있으면 억제되므로 **개발 중엔 안 보이고 시연장에서
 * 터진다.** 그래서 네트워크 왕복은 [ScanPipeline][com.meomchit.analysis.ScanPipeline] 안에서
 * **자체 예산(링크 하나에 5초, 문자 한 통에 8초)**으로 잘리고, 여기서는 그보다 조금 긴 벽시계 한도를 하나 더 씌운다.
 * 이 한도는 서버를 기다리는 구간만 끊는다 — 파이프라인의 예산이 어떤 이유로든 지켜지지 않았을 때를 위한 두 번째 겹이다.
 * 저장 전에 걸리면 그 문자의 판정은 저장도 알림도 없이 사라진다 — 그래서 파이프라인의 예산이 먼저 끝나야 한다.
 * 저장·알림 구간은 끊지 못한다: Room 의 insert 는 시작하면 취소되지 않고, 파이프라인도 그 구간을 끊기지 않게 묶어 두었다
 * (저장만 되고 알림이 빠지는 일이 없게). 그 구간이 오래 걸리면 `pending.finish()` 도 그만큼 늦는다 — 보통 수십 ms 다.
 * (전에는 이 한도가 8초이고 파이프라인은 링크마다 5초를 따로 써서, 링크가 둘 이상이고 서버가 느리면 여기서 끊겼다.)
 *
 * 참고로 SMS_RECEIVED 는 수신 앱에 **20초짜리 임시 전력 화이트리스트**를 붙여준다
 * (`REASON_EVENT_SMS`). Doze 중이어도 이 창 안에서는 네트워크가 살아 있다 —
 * 그래서 10초 안쪽에서 서버를 부르는 지금 구조가 성립한다. 더 오래 걸리는 작업이
 * 필요해지면 그때 shortService 포그라운드 서비스로 넘긴다(⑧에서 실서버가 느리면 검토).
 *
 * 어떤 예외가 나도 브로드캐스트는 정상 종료시킨다. 여기서 죽으면 사용자 폰의
 * 문자 수신 경로에 크래시 로그가 쌓인다 — `LinkGuardActivity` 와 같은 fail-open 원칙이다.
 */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // 보호자 휴대폰은 문자를 검사하지 않는다(⑤ 역할 분기 — 화면이 아니라 입구에서 가른다).
        if (com.meomchit.policy.AppRole.isGuardian) return

        val parts = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }
            .getOrNull()
            ?.filterNotNull()
            .orEmpty()
        if (parts.isEmpty()) {
            Log.w(TAG, "SMS_RECEIVED 인데 메시지가 비어 있다 — 무시한다")
            return
        }

        // 긴 문자는 여러 조각(멀티파트)으로 쪼개져 **한 번의 브로드캐스트**에 실려 온다.
        // 한글은 UCS-2 라 67자마다 갈리므로 조각 하나만 보면 URL 이 반토막 난다.
        // 반드시 이어붙인 다음에 링크를 찾는다.
        // 배열 순서가 곧 세그먼트 순서다(InboundSmsHandler 가 pdus[sequence-1] 로 채운다).
        // **구분자를 넣으면 안 된다** — 실측에서 URL 이 정확히 경계에서 잘렸다:
        //   'http://kb' | '-verify.example.com/a1b2'
        //   'http://telecom-bill.' | 'example.co.kr/view/9f3a2b'  ← 뒤 조각만 보면 다른 도메인이다
        val body = parts.joinToString("") { it.messageBody ?: it.displayMessageBody ?: "" }
        // displayOriginatingAddress 는 알파뉴메릭 발신자(예: "KB국민은행")도 그대로 준다.
        val sender = parts.first().displayOriginatingAddress ?: parts.first().originatingAddress
        val receivedAt = parts.first().timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()

        val pending = goAsync()
        ServiceLocator.scanScope.launch {
            try {
                // `onMessage` 자체가 null 을 돌려줄 수 있다(빈 문자). 그 null 과
                // 시간 초과의 null 을 구분하지 않으면 정상 문자마다 초과 로그가 찍힌다.
                val finished = withTimeoutOrNull(RECEIVER_BUDGET_MS) {
                    ServiceLocator.scanPipeline.onMessage(sender, body, receivedAt)
                    true
                }
                if (finished == null) Log.e(TAG, "문자 처리가 ${RECEIVER_BUDGET_MS}ms 를 넘겼다 (저장이 시작됐으면 알림까지는 끝났다)")
            } catch (t: Throwable) {
                Log.e(TAG, "문자 처리 중 예외 — 문자 수신 경로를 막지 않고 넘어간다", t)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "Meomchit"

        /** 시스템 한도(10초)보다 안쪽이고 파이프라인의 문자 한 통 예산(8초)보다 뒤. 저장·알림 구간은 이 한도로 끊기지 않는다. */
        const val RECEIVER_BUDGET_MS = 9_500L
    }
}
