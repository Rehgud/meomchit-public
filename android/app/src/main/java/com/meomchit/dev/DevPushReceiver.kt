package com.meomchit.dev

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.meomchit.BuildConfig
import com.meomchit.ServiceLocator
import com.meomchit.network.NetworkModule
import com.meomchit.network.fake.FakeCoreApi
import com.meomchit.push.PushMessage
import kotlinx.coroutines.launch

/**
 * 개발용 — `adb shell am broadcast` 로 FCM 을 흉내 낸다. **제품 기능이 아니다.**
 * 매니페스트는 debug 소스셋에만 있고, 시연 빌드는 `enabled=false` 로 컴포넌트가 꺼진다.
 *
 * extras → `Map<String,String>` → [com.meomchit.push.PushInbox.handle]. ⑧에서 FCM 서비스가 `RemoteMessage.data` 로
 * 같은 함수를 부른다. 변환 규칙(조사 실측): `--esa a,b` 는 String[] 로 오므로 JSON 배열 문자열로 바꾸고,
 * 나머지는 `toString()`. `--ez`·`--ei` 도 문자열이 된다 — FCM 도 그렇다.
 *
 * mock 모드 함정: 자녀 휴대폰에 POLICY_UPDATE 를 넣으면 PushInbox 가 캐시에 적용한 뒤 sync 를 도는데,
 * sync 는 이 프로세스의 FakeCoreApi 목록으로 캐시를 **통째로** 갈아끼운다 → 방금 적용한 도메인이 사라진다.
 * 그래서 여기서만 fake 에 같은 목록을 먼저 심는다. 제품 코드(PushInbox)에는 mock 분기가 없다.
 */
class DevPushReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.UI_PLAYGROUND) return
        if (intent.action != ACTION) return
        val data = intent.extras?.keySet().orEmpty().associateWith { key ->
            when (val v = intent.extras?.get(key)) {
                null -> ""
                is Array<*> -> v.joinToString(prefix = "[", postfix = "]", separator = ",") { "\"$it\"" }
                else -> v.toString()
            }
        }
        Log.i(TAG, "adb 푸시 수신 $data")
        if (BuildConfig.USE_FAKE_API && data["type"] == "POLICY_UPDATE") {
            (NetworkModule.coreApi as? FakeCoreApi)?.devSeedBlocked(
                (PushMessage.parse(data) as? PushMessage.PolicyUpdate)?.blockedDomains.orEmpty()
            )
        }
        val pending = goAsync()
        ServiceLocator.scanScope.launch {
            try {
                ServiceLocator.pushInbox.handleWithinBudget(data, via = "adb")   // FCM 서비스와 같은 예산·같은 실패 처리
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "com.meomchit.dev.PUSH"
        private const val TAG = "MeomchitPush"
    }
}
