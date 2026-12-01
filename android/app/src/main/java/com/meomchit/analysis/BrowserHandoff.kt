package com.meomchit.analysis

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log

/**
 * 링크를 **우리가 아닌** 브라우저로 넘긴다.
 *
 * ①.5 에서 `LinkGuardActivity` 안에 있던 것을 ④에서 꺼냈다. 경고 화면(S3)의
 * "그래도 열기"가 같은 일을 해야 하는데, 거기서 규칙을 다시 쓰면 아래 두 함정을
 * 한 번 더 밟게 된다 — 실제로 ①.5 에서 한 번 밟았다.
 *
 * 1. **`MATCH_ALL` 이 필수다.** flags=0(MATCH_DEFAULT_ONLY)으로 조회하면 **우리가 기본
 *    브라우저이므로 우리 자신만 돌아오고**, 그걸 setPackage 하면 무한루프가 된다.
 *    플랫폼 자신도 `BrowserRoleBehavior` 에서 같은 이유로 MATCH_ALL 을 쓴다.
 * 2. **반드시 `setPackage` 로 명시 인텐트를 만든다.** 암시적으로 던지면 우리가 다시 받는다.
 */
object BrowserHandoff {

    /**
     * @return 넘기는 데 성공했으면 true. 다른 브라우저가 아예 없으면 false —
     *   호출부가 "열 수 없다"를 사용자에게 말해야 한다. 조용히 아무 일도 안 하면
     *   사용자는 앱이 고장 났다고 생각한다.
     */
    fun open(context: Context, url: Uri): Boolean {
        val target = otherBrowsers(context).firstOrNull()
        if (target == null) {
            // 다른 브라우저가 없는 기기. ⑥단계에서 내장 WebView 폴백을 붙인다.
            Log.w(TAG, "넘길 브라우저가 없다 — 내장 뷰어 폴백이 필요하다")
            return false
        }
        return runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, url).apply {
                    setPackage(target)
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    // 우리 태스크를 지워서 뒤로가기가 경고 화면으로 안 돌아오게 한다.
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
            )
            Log.i(TAG, "FORWARDED to $target")
            true
        }.getOrElse {
            Log.e(TAG, "브라우저로 넘기지 못했다", it)
            false
        }
    }

    /** 플랫폼이 "브라우저"를 판정할 때 쓰는 것과 동일한 프로브. */
    private fun otherBrowsers(context: Context): List<String> {
        val probe = Intent(Intent.ACTION_VIEW, Uri.fromParts("http", "", null))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        @Suppress("DEPRECATION")
        return context.packageManager.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != context.packageName }   // 자기 자신 제거 = 루프 차단
    }

    private const val TAG = "Meomchit"
}
