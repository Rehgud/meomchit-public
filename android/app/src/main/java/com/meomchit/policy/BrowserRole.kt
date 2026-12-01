package com.meomchit.policy

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * 기본 브라우저(ROLE_BROWSER) 보유 여부.
 *
 * ①.5 스파이크에서 확인된 것: 이걸 보유하지 못하면 링크가 **아예 우리에게 오지 않는다.**
 * Android 12+ 에서 인텐트 선택창은 뜨지 않고, 역할 보유자는 항상 누군가 있다(비우면 Chrome 이
 * 즉시 복귀). 즉 폴백이 없다 — 이 역할이 없으면 원격 차단 기능 전체가 죽어 있는 상태다.
 *
 * 그래서 이건 "권한 하나 더"가 아니라 **보호가 켜졌는지 꺼졌는지 그 자체**이고,
 * 홈 화면이 그 사실을 사용자에게 말해줘야 한다.
 */
object BrowserRole {

    /** 우리가 기본 브라우저인가 = 링크 검사가 실제로 작동하는가. */
    fun isHeld(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val rm = context.getSystemService(RoleManager::class.java) ?: return false
        return runCatching {
            rm.isRoleAvailable(RoleManager.ROLE_BROWSER) && rm.isRoleHeld(RoleManager.ROLE_BROWSER)
        }.getOrDefault(false)
    }

    /**
     * 역할 요청 인텐트. **반드시 `startActivityForResult` 계열로 던져야 한다** —
     * `startActivity` 로 던지면 호출자 패키지가 null 이라 시스템이 다이얼로그를 띄우지 않고
     * 조용히 끝난다(①.5 에서 확인).
     *
     * 다이얼로그는 라디오를 고른 뒤 확인을 눌러야 하므로 **2탭**이 필요하다.
     * 사용자가 "다시 묻지 않음"을 체크하면 이후 요청이 영구 무반응이 되므로,
     * 실패가 반복되면 [settingsIntent] 로 안내한다.
     */
    fun requestIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val rm = context.getSystemService(RoleManager::class.java) ?: return null
        if (!rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) return null
        return rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
    }

    /** 다이얼로그가 뜨지 않을 때의 우회 경로 — 시스템 기본 앱 설정. */
    fun settingsIntent(): Intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

    /** 편의: 액티비티에서 역할을 요청한다. 다이얼로그가 불가능하면 설정 화면으로 보낸다. */
    fun request(activity: Activity, requestCode: Int) {
        val intent = requestIntent(activity)
        if (intent != null) {
            activity.startActivityForResult(intent, requestCode)
        } else {
            activity.startActivity(settingsIntent())
        }
    }
}
