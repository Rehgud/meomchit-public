package com.meomchit.policy

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.meomchit.push.FcmToken

/**
 * 이 휴대폰이 누구의 것인가 — 앱은 하나고 역할로 갈린다(APP_UX_SPEC 3절).
 *
 * 화면 문구에는 "자녀/보호자"를 쓰지 않는다(본인이 "자녀"로 불리는 건 어색하다). 코드에서만 쓴다.
 * - [CHILD]   — 문자를 검사하고 링크를 가로채는 휴대폰. S2·S3·S4·S5.
 * - [GUARDIAN] — 알림을 받아 차단하는 휴대폰. G1·G2.
 */
enum class Role { CHILD, GUARDIAN }

/**
 * 역할 저장. [com.meomchit.ui.theme.AppTextSize] 와 같은 꼴 — SharedPreferences 한 값, 프로세스 시작 때 읽는다.
 *
 * **세 입구가 다 읽는다**(⑤ 조사 T6): `SmsReceiver`(보호자면 무시) · `LinkGuardActivity`(보호자면 통과) ·
 * `ServiceLocator.init`. 화면에서만 가르면 보호자 휴대폰이 문자를 검사하고 링크를 가로챈다.
 * 그래서 Room 이 아니라 prefs 다 — 리시버·트램폴린이 액티비티 밖에서 동기로 읽어야 한다.
 *
 * `null` = 아직 안 골랐다 → 첫 화면이 S1(역할 선택). P0 에서 바꾸는 길은 재설치(또는 개발용 띠의 [역할 초기화]).
 */
object AppRole {
    var current: Role? by mutableStateOf(null)
        private set

    val isGuardian: Boolean get() = current == Role.GUARDIAN

    fun load(context: Context) {
        val saved = prefs(context).getString(KEY, null)
        current = Role.entries.firstOrNull { it.name == saved }
    }

    fun set(context: Context, role: Role) {
        current = role
        prefs(context).edit().putString(KEY, role.name).apply()
        // 역할이 곧 서버1 기기 ID(자녀/보호자)다 — 고르는 순간 그 이름으로 토큰을 등록한다.
        // 다른 역할에서 바꿔 왔으면 서버1이 409 로 거절하고, FcmToken 이 새 토큰을 받아 다시 보낸다.
        FcmToken.sync(context, "role")
    }

    /** 개발용. S1 을 다시 보려고 재설치하지 않기 위한 것. */
    fun clear(context: Context) {
        current = null
        prefs(context).edit().remove(KEY).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val PREFS = "meomchit.role"
    private const val KEY = "role"
}
