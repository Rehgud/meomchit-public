package com.meomchit.policy

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * 보호가 실제로 켜져 있으려면 통과해야 하는 관문들. **순서가 곧 온보딩 순서**다
 * (APP_UX_SPEC S1 표 2·3·4번).
 *
 * ## 왜 이 enum 이 필요했나
 *
 * ①.5 까지는 관문이 하나(기본 브라우저)였고 홈은 `protectionActive: Boolean` 로 충분했다.
 * ③에서 문자 수신·알림이 붙으면서 **꺼져 있을 수 있는 이유가 셋**이 됐다.
 * boolean 을 셋 늘리면 홈 헤더가 8가지 경우로 갈라지고, 그중 어떤 조합에서
 * "무엇을 눌러야 하는지"가 사라진다 — ①에서 이미 한 번 겪은 실패다.
 *
 * 그래서 **한 번에 하나씩만 묻는다.** `firstMissing()` 이 지금 막고 있는 관문 하나를
 * 돌려주고, 홈은 그 하나에 대한 버튼 하나만 보여준다.
 * APP_UX_SPEC S1 이 "권한을 한 화면에 몰아서 요청하지 않는다"고 한 것과 같은 규칙이다.
 *
 * 안드로이드 타입에 의존하지 않는 순수 enum 이라 제품 컴포저블이 그대로 받을 수 있다.
 */
enum class ProtectionGate {
    /** 문자 권한([ProtectionGates.SMS_PERMISSIONS]) — 없으면 검사할 것이 들어오지 않는다(장문 문자 권한만 빠졌으면 단문은 계속 검사된다). */
    SMS,

    /** `POST_NOTIFICATIONS`(Android 13+) — 없으면 위험을 찾아도 알릴 방법이 없다. */
    NOTIFICATION,

    /** `ROLE_BROWSER` — 없으면 링크 탭이 우리에게 오지 않는다(①.5). 원격 차단 전체가 죽는다. */
    BROWSER,
}

object ProtectionGates {

    /**
     * 지금 보호를 막고 있는 첫 관문. 전부 통과했으면 null.
     *
     * 순서는 **피해가 큰 것이 아니라 사용자가 밟는 순서**다. 문자를 못 읽으면
     * 알림도 브라우저도 의미가 없으므로 SMS 가 먼저다.
     */
    fun firstMissing(context: Context, role: Role? = AppRole.current): ProtectionGate? = when {
        // 보호자 휴대폰은 문자를 읽지도 링크를 가로채지도 않는다 — 알림 하나만 묻는다(⑤).
        role == Role.GUARDIAN -> if (hasNotification(context)) null else ProtectionGate.NOTIFICATION
        !hasSms(context) -> ProtectionGate.SMS
        !hasNotification(context) -> ProtectionGate.NOTIFICATION
        !BrowserRole.isHeld(context) -> ProtectionGate.BROWSER
        else -> null
    }

    /**
     * 문자 관문이 요구하는 권한. 단문은 `RECEIVE_SMS` 하나로 오지만 장문 문자(LMS)·MMS 는 도착 알림(`RECEIVE_MMS`)을 받고
     * 보관함에서 본문을 읽어야(`READ_SMS`) 검사된다([com.meomchit.sms.MmsInbox]). 셋은 같은 권한 그룹이라 한 번에 묻는다.
     */
    val SMS_PERMISSIONS = arrayOf(
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.RECEIVE_MMS,
        Manifest.permission.READ_SMS,
    )

    /** 셋 다 있어야 통과다 — 하나라도 빠지면 장문 문자가 검사 없이 지나가는데 홈은 "보호 중"이라 말하게 된다. */
    fun hasSms(context: Context): Boolean = SMS_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /** Android 12 이하에는 알림 런타임 권한이 없다 — 그 기기에서는 항상 통과다. */
    fun hasNotification(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
}
