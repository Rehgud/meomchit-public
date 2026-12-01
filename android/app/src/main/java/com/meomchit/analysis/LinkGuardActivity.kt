package com.meomchit.analysis

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.meomchit.ServiceLocator
import com.meomchit.analysis.model.LocalVerdict
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.ui.WarnActivity

/**
 * ①.5 스파이크 — 링크 가로채기 트램폴린.
 *
 * 우리가 기본 브라우저(ROLE_BROWSER)를 보유하면 폰의 **모든** http/https 링크가 여기로 온다.
 * 그래서 이 클래스의 제1 원칙은 "빠르고, 조용하고, 절대 죽지 않는다" 이다.
 *
 * - 빠르게: 정책은 메모리 동기 조회. ③의 판정은 행 하나를 예산(300ms) 안에서 읽는다([LinkVerdicts]).
 * - 조용히: Theme.NoDisplay + onCreate 안에서 finish(). 안전한 링크는 화면이 안 뜬다.
 * - 안 죽게: **fail-open.** 어떤 예외가 나든 무조건 브라우저로 넘긴다.
 *   여기서 죽으면 사용자 폰에서 웹이 통째로 안 열린다. 시연 중이면 치명적이다.
 *
 * ## 판정 순서 (④(b), 2026-09-09)
 *
 * 1. 보호자 차단 목록 → S5 (뒤집을 수 없는 결정)
 * 2. ③에서 이 호스트에 내린 판정이 🔴 → S3 🔴 (매번 묻는다)
 * 3. 🟡 → S3 🟡 (단, "그래도 열기" 뒤 10분은 통과)
 * 4. 판정이 없고 카메라 앱이 연 링크(QR 코드) → 확인 화면 → 🔴·🟡 이면 S3, 🟢 이면 브라우저 (2026-10-25)
 * 5. 그 외(🟢·판정 없음·오래됨·조회 실패) → 브라우저
 */
class LinkGuardActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val url: Uri? = intent?.data
        if (url == null) {
            finish()
            return
        }

        try {
            // 보호자 휴대폰은 링크를 가로채지 않는다(역할은 화면이 아니라 입구에서 가른다).
            if (com.meomchit.policy.AppRole.isGuardian) {
                forwardToBrowser(url)
                return
            }
            when (val verdict = ServiceLocator.policyCache.judge(url.host)) {
                is LocalVerdict.Blocked -> {
                    Log.i(TAG, "BLOCKED host=${url.host} rule=${verdict.reason}")
                    startActivity(WarnActivity.blockedIntent(this, url, verdict))
                }
                LocalVerdict.PassThrough -> judgeByScan(url)
            }
        } catch (t: Throwable) {
            // fail-open. 판정 실패는 사용자를 가두는 이유가 될 수 없다.
            Log.e(TAG, "판정 중 예외 — 브라우저로 통과시킨다", t)
            runCatching { forwardToBrowser(url) }
        } finally {
            // NoDisplay 테마는 onResume 완료 전 finish() 를 요구한다. 반드시 동기로 끝낸다.
            finish()
        }
    }

    private fun judgeByScan(url: Uri) {
        val scan = LinkVerdicts.lookup(ServiceLocator.scanDao, url)
        val level = scan?.let(LinkVerdicts::riskOf)
        when {
            scan != null && level == RiskLevel.DANGER -> {
                Log.i(TAG, "WARN(DANGER) host=${url.host} scanId=${scan.id}")
                startActivity(WarnActivity.scanIntent(this, scan.id, RiskLevel.DANGER))
            }
            scan != null && level == RiskLevel.WARNING && !LinkVerdicts.isAllowed(url) -> {
                Log.i(TAG, "WARN(WARNING) host=${url.host} scanId=${scan.id}")
                startActivity(WarnActivity.scanIntent(this, scan.id, RiskLevel.WARNING))
            }
            scan == null && referrer?.host in QR_APPS -> {
                Log.i(TAG, "CHECK(QR) host=${url.host} from=${referrer?.host}")
                startActivity(WarnActivity.checkIntent(this, url.toString(), openIfSafe = true))
            }
            else -> {
                // from: 어느 앱이 연 링크인가. 카메라 앱이 QR 코드 링크를 우리에게 넘기는지를 실기기 로그로 본다(QR_APPS).
                Log.i(TAG, "PASS host=${url.host} scan=${level ?: "없음"} from=${referrer?.host}")
                forwardToBrowser(url)
            }
        }
    }

    /**
     * 우리를 제외한 다른 브라우저로 넘긴다.
     * 규칙(MATCH_ALL · setPackage)은 [BrowserHandoff] 에 있다 — S3 의 "그래도 열기"가
     * 같은 일을 해야 해서 ④에서 꺼냈다.
     */
    private fun forwardToBrowser(url: Uri) {
        BrowserHandoff.open(this, url)
    }

    private companion object {
        const val TAG = "Meomchit"

        /**
         * QR 코드를 읽어 링크를 여는 카메라 앱들. 여기서 온 링크는 처음 보는 주소라도 그냥 넘기지 않고 **열기 전에 확인한다**(큐싱) —
         * 문자 속 링크는 도착할 때 이미 검사했지만, QR 코드는 링크를 누르는 그 순간이 처음 보는 때다.
         * 삼성 카메라·QR 리더·빅스비 비전, 구글 렌즈·픽셀 카메라. 구글 앱(검색)은 넣지 않는다 — 검색 결과를 누를 때마다 확인 화면이 뜬다.
         * 패키지 이름은 [Activity.getReferrer] 로 안다(링크를 연 앱. 시스템이 채우고, 앱이 EXTRA_REFERRER 로 직접 밝히기도 한다).
         */
        val QR_APPS = setOf(
            "com.sec.android.app.camera",
            "com.sec.android.QRreader",
            "com.samsung.android.visionintelligence",
            "com.google.ar.lens",
            "com.google.android.GoogleCamera",
        )
    }
}
