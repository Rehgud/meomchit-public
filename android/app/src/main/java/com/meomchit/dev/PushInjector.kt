package com.meomchit.dev

import android.util.Log
import com.meomchit.BuildConfig
import com.meomchit.ServiceLocator
import com.meomchit.network.NetworkModule
import com.meomchit.network.fake.FakeCoreApi
import com.meomchit.policy.AppRole
import com.meomchit.policy.Role
import kotlinx.coroutines.launch

/**
 * 개발용 푸시 주입 — 개발용 띠 버튼. adb 없는 실기기 리허설에서 흐름을 재현한다(SmsInjector 와 같은 원칙:
 * 리시버를 흉내 내지 않고 [com.meomchit.push.PushInbox] 를 직접 부른다).
 *
 * 역할에 맞는 캔 페이로드 하나를 넣는다 — 보호자면 DANGER_DETECTED(시연 대본 문자), 자녀면 POLICY_UPDATE.
 */
object PushInjector {

    private var n = 0

    fun injectForCurrentRole() {
        val data: Map<String, String> = when (AppRole.current) {
            Role.GUARDIAN -> {
                n++
                mapOf(
                    "type" to "DANGER_DETECTED",
                    "childId" to ServiceLocator.DEMO_CHILD_ID,
                    "url" to if (n % 2 == 1) "http://kbstarr-verify.tk/login" else "http://fakebank-login.com/secure",
                    "riskLevel" to "DANGER",
                    // 앱을 다시 켜도 겹치지 않게 — 같은 eventId 는 PushInbox 가 다시 울리지 않는다.
                    "eventId" to "dev-${System.currentTimeMillis()}",
                    "sender" to if (n % 2 == 1) "01099998888" else "01012345678",
                    "title" to "위험한 링크예요",
                    "summaryMessage" to "이 링크를 열지 마세요.",
                    "detailReasons" to """["누구나 공짜로 만들 수 있는 주소예요.","국민은행 공식 주소와 아주 비슷하게 흉내 냈어요."]""",
                )
            }
            Role.CHILD -> {
                val domains = listOf("kbstarr-verify.tk")
                if (BuildConfig.USE_FAKE_API) (NetworkModule.coreApi as? FakeCoreApi)?.devSeedBlocked(domains)
                mapOf(
                    "type" to "POLICY_UPDATE",
                    "blockedDomains" to domains.joinToString(prefix = "[", postfix = "]") { "\"$it\"" },
                    "blockedSenders" to "[]",
                    "strictMode" to "false",
                )
            }
            null -> { Log.w(TAG, "역할이 없어 푸시를 주입하지 않는다"); return }
        }
        Log.i(TAG, "개발용 푸시 주입 ${data["type"]}")
        ServiceLocator.scanScope.launch {
            ServiceLocator.pushInbox.handleWithinBudget(data, via = "devbar")
        }
    }

    private const val TAG = "MeomchitPush"
}
