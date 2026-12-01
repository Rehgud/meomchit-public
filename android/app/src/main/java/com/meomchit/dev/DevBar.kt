package com.meomchit.dev

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 개발용 상태 전환 띠. **제품 UI 가 아니다.**
 *
 * ## 왜 보라색인가 — 팀 규칙
 *
 * `#6650A4` 는 Android Studio Compose 템플릿의 기본 보라색(Purple40)이고,
 * 이 프로젝트의 디자인 시스템이 **명시적으로 금지한 색**이다
 * (`ui/theme/Color.kt` 의 팔레트 어디에도 없다).
 *
 * 그래서 이 색을 개발용 전용으로 예약한다. 규칙은 한 줄이다:
 *
 *   **보라색이 보이면 그건 제품이 아니라 개발용이다.**
 *
 * ## 어떻게 끄나
 *
 *     ./gradlew assembleDebug -PmeomchitUiPlayground=false
 *
 * 게이트는 `BuildConfig.UI_PLAYGROUND` 이고 **`BuildConfig.DEBUG` 를 쓰지 않는다** —
 * 시연 APK 자체가 debug 빌드라 DEBUG 는 이 프로젝트에서 게이트가 될 수 없다.
 *
 * ## 이 파일의 규칙
 *
 * - 이 패키지(`dev/`)의 코드는 제품 화면에서 호출하지 않는다. 조립은 `MainActivity` 에서만 한다.
 * - 색·치수를 `ui/theme` 에서 가져오지 않고 여기서 직접 정의한다.
 * - 접근성 기준(60dp·18sp)을 여기엔 적용하지 않는다. 사용자가 볼 화면이 아니다.
 *
 * @param showStates 자녀 홈의 하드코딩 상태 전환(이전/다음). 보호자 홈에는 없다.
 */
private val DevPurple = Color(0xFF6650A4)
private val DevPurpleDark = Color(0xFF4A386F)
private val DevOn = Color(0xFFFFFFFF)
private val DevOnDim = Color(0xFFD8CEEC)

@Composable
fun DevBar(
    index: Int,
    total: Int,
    stateName: String,
    apiTarget: String,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onInjectSms: () -> Unit,
    offline: Boolean = false,
    onToggleOffline: () -> Unit = {},
    showStates: Boolean = true,
    onInjectPush: () -> Unit = {},
    onResetRole: () -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(DevPurple)
            // statusBars inset 을 여기서 소비한다 → 아래 제품 화면은 top inset 을 다시 넣지 않는다(MainActivity 가 명시적으로 소비).
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText(
                    "개발용 · 시연 빌드에는 없음",
                    style = TextStyle(color = DevOnDim, fontSize = 11.sp, fontWeight = FontWeight.W400),
                )
                BasicText(
                    if (showStates) "${index + 1}/$total  $stateName" else stateName,
                    style = TextStyle(color = DevOn, fontSize = 14.sp, fontWeight = FontWeight.W700),
                )
            }
            if (showStates) {
                DevButton("이전", onPrev)
                Spacer(Modifier.width(4.dp))
                DevButton("다음", onNext)
            } else {
                DevButton("역할 초기화", onResetRole)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                "API: $apiTarget",
                Modifier.weight(1f),
                style = TextStyle(color = DevOnDim, fontSize = 11.sp),
            )
            if (showStates) {
                // 문자 주입 — `adb emu sms send` 와 같은 경로(ScanPipeline)를 탄다.
                DevButton("문자 주입", onInjectSms)
                Spacer(Modifier.width(4.dp))
            }
            // 푸시 주입 — adb am broadcast 와 같은 경로(PushInbox). 보호자면 위험 감지, 자녀면 정책 갱신.
            DevButton("푸시 주입", onInjectPush)
            Spacer(Modifier.width(4.dp))
            // mock 을 통째로 끊는다(FakeSwitch). 핫스팟이 끊긴 시연 재현용.
            DevButton(if (offline) "서버 잇기" else "서버 끊기", onToggleOffline)
        }
    }
}

@Composable
private fun DevButton(label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        Modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 40.dp)
            .background(if (pressed) DevPurpleDark else Color(0x33FFFFFF))
            .clickable(interactionSource = source, indication = null) { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = TextStyle(color = DevOn, fontSize = 14.sp, fontWeight = FontWeight.W700, textAlign = TextAlign.Center),
        )
    }
}
