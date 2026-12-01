package com.meomchit.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.meomchit.ui.theme.Canvas
import com.meomchit.ui.theme.DangerSurface
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkOnCaution
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.OnCautionPanel
import com.meomchit.ui.theme.OnCautionRule
import com.meomchit.ui.theme.OnCautionSecondary
import com.meomchit.ui.theme.OnDanger
import com.meomchit.ui.theme.OnDangerPanel
import com.meomchit.ui.theme.OnDangerRule
import com.meomchit.ui.theme.OnDangerSecondary
import com.meomchit.ui.theme.Paper
import com.meomchit.ui.theme.RuleHeading
import com.meomchit.ui.theme.SurfaceCaution

/**
 * 신호별 전면 면·글자 색. **여기 있는 조합은 전부 DESIGN.md 3절의 "화면별 실제 조합" 표에서 왔다.**
 * 새 조합을 만들려면 대비를 계산해서 그 표에 먼저 추가한다.
 *
 * S3(경고)·G2(보호자 알림 상세)가 같은 면을 쓴다 — 검증된 대비 조합을 복사하지 않는다(⑤에서 WarnScreen 에서 꺼냈다).
 */
data class SignalSurface(
    val background: Color,
    val onSurface: Color,
    val onSurfaceSecondary: Color,
    val rule: Color,
    /** "이렇게 판단했어요" 근거 묶음의 면. 그 위 글자 대비가 면보다 **올라가는** 쪽으로만 칠한다(Color.kt). */
    val panel: Color,
    /** 신호색 면 위라 도형을 반전해야 하는가. */
    val invertMark: Boolean,
    /** 버튼·링크가 놓이는 면. 도형 반전과 **별개 판단**이다 — [ActionSurface] 주석 참조. */
    val actions: ActionSurface,
)

@Composable
fun signalSurface(signal: Signal): SignalSurface = when (signal) {
    Signal.DANGER -> SignalSurface(
        background = DangerSurface,              // 흰 글자 9.77:1 (AAA)
        onSurface = OnDanger,
        onSurfaceSecondary = OnDangerSecondary,  // #FFD9D9 on #8E0000 = 7.52:1 (AAA)
        rule = OnDangerRule,
        panel = OnDangerPanel,
        invertMark = true,
        actions = ActionSurface.Danger,
    )
    Signal.CAUTION -> SignalSurface(
        background = SurfaceCaution,             // 먹 글자 8.36:1 (AAA) — 다크 모드에서도 같은 면·같은 먹
        onSurface = InkOnCaution,
        onSurfaceSecondary = OnCautionSecondary, // #5A3A00 on #F0A500 = 4.94:1 (AA)
        rule = OnCautionRule,
        panel = OnCautionPanel,
        invertMark = true,
        actions = ActionSurface.Caution,         // 흰 버튼은 앰버 위에서 2.08:1 — 반전하지 않는다
    )
    // 🟢 은 QR 코드를 확인했을 때만 이 화면에 온다(종이 면 — 라이트/다크를 따른다).
    Signal.SAFE -> SignalSurface(
        background = Paper,
        onSurface = Ink,
        onSurfaceSecondary = InkSecondary,
        rule = RuleHeading,
        panel = Canvas,
        invertMark = false,
        actions = ActionSurface.Paper,
    )
}
