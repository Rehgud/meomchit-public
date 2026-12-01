package com.meomchit

import android.app.Application
import com.meomchit.policy.AppRole
import com.meomchit.ui.theme.AppTextSize

class MeomchitApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 링크 탭도 문자 수신도 앱이 죽어 있을 때 들어온다. 두 경로 모두 진입 즉시
        // 판정을 내려야 하므로 프로세스 시작 시점에 정책 캐시·DB·알림 채널을 먼저 세운다.
        // (SmsReceiver 는 여기가 끝난 뒤에야 onReceive 를 받는다 — 순서가 보장된다.)
        // 역할은 init 보다 먼저 — 리시버·트램폴린·정책 동기화가 역할을 본다(⑤).
        AppRole.load(this)
        ServiceLocator.init(this)
        // 앱 글자 크기(홈에서 고른 값). 경고·차단 화면이 홈보다 먼저 뜰 수 있으므로 여기서 읽는다.
        AppTextSize.load(this)
    }
}
