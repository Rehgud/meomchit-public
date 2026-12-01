package com.meomchit.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * 앱 안의 글자 크기 설정 (2026-09-09, 팀장 요청 "폰트나 UI 크기가 너무 큰 것 같은데 설정에서 조절할 수 있게").
 *
 * DESIGN.md 2절의 답은 "시스템 글꼴 크기 설정을 그대로 따른다"였다. 그건 맞지만 **고령 사용자는
 * 시스템 설정을 찾지 못한다** — 토스 큰글씨·네이버 큰글씨판·삼성 쉬운 모드가 전부 앱 안에 조절을
 * 두는 이유다. 그래서 시스템 배율 **위에** 앱 배율을 곱한다.
 *
 * 레버는 `LocalDensity.fontScale` 하나다. 이 앱의 크기는 전부 sp 에서 나오므로(글자·신호 도형·
 * 불릿 열·버튼 높이) 하나를 돌리면 화면 전체가 같은 비율로 움직이고, `compact` 분기
 * (fontScale ≥ 1.4)도 그대로 작동한다 — "아주 크게"가 정확히 그 문턱이다.
 *
 * 기본값은 보통(×1.0) = DESIGN.md 의 표준 근거값(본문 18sp). "작게"의 하한은 Caption16 이
 * 14sp 가 되는 0.875 — 그 아래는 이 앱이 스스로 금지한 크기다(DESIGN 2절 "14sp 이하 금지").
 */
enum class TextSize(val label: String, val scale: Float) {
    SMALL("작게", 0.875f),
    NORMAL("보통", 1.0f),
    LARGE("크게", 1.15f),
    XLARGE("아주 크게", 1.4f),
}

/**
 * 프로세스 전체가 공유하는 현재 값. 홈에서 바꾸면 경고·차단 화면도 같은 값을 읽는다.
 * Compose 상태라 바꾸는 즉시 화면이 다시 그려진다 — 미리보기가 곧 적용이다.
 */
object AppTextSize {
    var current: TextSize by mutableStateOf(TextSize.NORMAL)
        private set

    fun load(context: Context) {
        val saved = prefs(context).getString(KEY, null)
        current = TextSize.entries.firstOrNull { it.name == saved } ?: TextSize.NORMAL
    }

    fun set(context: Context, size: TextSize) {
        current = size
        prefs(context).edit().putString(KEY, size.name).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val PREFS = "meomchit.ui"
    private const val KEY = "text_size"
}

/**
 * setContent 바로 안에서 한 번 감싼다. 아래의 모든 sp 가 시스템 배율 × 앱 배율로 환산된다.
 * 휴대폰의 라이트/다크 설정([ProvidePalette])도 여기서 같이 건다 — 모든 액티비티가 이미 이것 하나로 감싸고 있다.
 */
@Composable
fun ProvideTextSize(content: @Composable () -> Unit) {
    val base = LocalDensity.current
    val scaled = Density(density = base.density, fontScale = base.fontScale * AppTextSize.current.scale)
    CompositionLocalProvider(LocalDensity provides scaled) { ProvidePalette(content) }
}
