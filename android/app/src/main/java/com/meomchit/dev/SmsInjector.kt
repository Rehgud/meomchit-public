package com.meomchit.dev

import android.util.Log
import com.meomchit.ServiceLocator
import kotlinx.coroutines.launch

/**
 * 개발용 문자 주입. **제품 기능이 아니다** — 보라색 띠에서만 부른다.
 *
 * `adb emu sms send` 는 에뮬레이터에서만 되고, 실기기 리허설(⑧ 이후)에서는 문자를
 * 직접 보내야 한다. 그때 통신사 문자를 기다리는 대신 여기서 넣는다.
 *
 * 중요한 것은 이게 **리시버를 흉내 내지 않는다**는 점이다. `SmsReceiver` 와 똑같이
 * [ScanPipeline.onMessage][com.meomchit.analysis.ScanPipeline.onMessage] 를 부른다 —
 * 그래서 이 버튼으로 확인한 동작은 실제 문자에서도 그대로 나온다.
 * 파이프라인이 리시버 안에 들어 있었다면 불가능했을 검증이다.
 */
object SmsInjector {

    private var next = 0

    /** 시연 시나리오에 실제로 쓰는 문장들. 세 종류가 신호등 3색에 대응한다. */
    private val SAMPLES = listOf(
        Sample("01012345678", "[Web발신] 국민지원금 신청 안내입니다. 대상자 확인 http://kbstarr-security.tk/login"),
        Sample("01087654321", "[Web발신] 택배 주소불명 반송예정 확인 http://bit.ly/test123"),
        Sample("15881255", "[Web발신] CJ대한통운 배송 안내 도착 https://www.cjlogistics.com/ko/tool/parcel"),
        Sample("01055556666", "어머니 오늘 저녁에 들를게요. 반찬 뭐 사갈까요?"),
    )

    private data class Sample(val sender: String, val body: String)

    /** 다음 표본을 파이프라인에 흘려 넣는다. 순환한다. */
    fun injectNext() {
        val s = SAMPLES[next % SAMPLES.size]
        next++
        Log.i(TAG, "개발용 문자 주입 #${next} — ${s.body.take(20)}…")
        ServiceLocator.scanScope.launch {
            runCatching { ServiceLocator.scanPipeline.onMessage(s.sender, s.body, System.currentTimeMillis()) }
                .onFailure { Log.e(TAG, "주입 처리 실패", it) }
        }
    }

    private const val TAG = "Meomchit"
}
