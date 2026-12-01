package com.meomchit.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import com.meomchit.ui.theme.DangerSurface
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkOnCaution
import com.meomchit.ui.theme.InkOnCautionPressed
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.OnCautionPressedText
import com.meomchit.ui.theme.OnDanger
import com.meomchit.ui.theme.OnDangerPressed
import com.meomchit.ui.theme.OnDangerPressedText
import com.meomchit.ui.theme.OnDangerSecondary
import com.meomchit.ui.theme.Paper
import com.meomchit.ui.theme.PressedDark
import com.meomchit.ui.theme.PressedLight
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.tapTarget

// Ripple 을 쓰지 않는다. indication = null + collectIsPressedAsState 로 배경색을 즉시 교체한다.
// 원형 파문은 DESIGN.md 4절 "애니메이션 최소"와 부딪히고, 고령 사용자에게는 즉시 바뀌는 면이 더 확실한 눌림 신호다.
//
// 모든 clickable 에 Role.Button 을 준다 — 도형을 침묵시키고 텍스트가 읽게 한 규칙(SignalMark)이
// 조작 요소에서 끊기면 TalkBack 은 "…두 번 탭하여 활성화"로만 끝난다(2026-09-08 검수).

/**
 * 액션이 놓이는 면. 색은 면이 정한다 — 호출부가 색을 고르지 않는다.
 *
 * - [Paper] 카드·시트: 기본 버튼 = 먹 면 + 종이색 글자(다크 모드에서는 둘이 뒤집힌다 — 밝은 면 + 어두운 글자 14.24:1).
 * - [Danger] 위험 전면(#8E0000): 기본 버튼 = **흰 면 + 붉은 글자**(9.77:1). 텍스트 링크 #FFD9D9.
 * - [Caution] 주의 전면(#F0A500): 기본 버튼은 **반전하지 않는다** — 흰 버튼은 앰버 위에서 2.08:1 이라
 *   경계가 사라진다. 먹 면 + 흰 글자(8.36:1). 텍스트 링크는 먹. 다크 모드에서도 같다(면이 같으므로).
 *   "면이 밝으면 버튼은 어둡게" — 도형 반전과 버튼 반전은 별개 판단이다(DESIGN.md 3절).
 */
enum class ActionSurface { Paper, Danger, Caution }

/**
 * 기본 버튼. **화면당 1개.** 두 번째 결정이 필요하면 TextAction 으로 내린다(DESIGN.md 4절).
 *
 * 비활성 상태를 만들지 않는다 — 고령 사용자는 흐린 버튼을 "고장"으로 읽는다.
 * 누를 수 없으면 버튼을 감춘다.
 *
 * modifier 순서가 스펙이다: fillMaxWidth → defaultMinSize → clip → background → clickable → padding.
 * padding 이 clickable **앞에** 오면 실터치 높이가 (64−40)=24dp 로 떨어진다.
 * 이 한 줄이 60dp 를 무너뜨리는 유일한 실수 패턴이다.
 */
@Composable
fun PrimaryAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    surface: ActionSurface = ActionSurface.Paper,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()

    val face: Color = when (surface) {
        ActionSurface.Danger -> if (pressed) OnDangerPressed else OnDanger
        ActionSurface.Caution -> if (pressed) InkOnCautionPressed else InkOnCaution
        ActionSurface.Paper -> if (pressed) PressedDark else Ink
    }
    val content: Color = when (surface) {
        ActionSurface.Danger -> DangerSurface
        ActionSurface.Caution -> OnDanger
        ActionSurface.Paper -> Paper
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Dim.buttonMinH)
            .clip(RoundedCornerShape(Dim.radiusButton))
            .background(face)
            .clickable(interactionSource = source, indication = null, role = Role.Button) { onClick() }
            .padding(vertical = Dim.padButtonV, horizontal = Dim.padButtonH),
        contentAlignment = Alignment.Center,
    ) {
        // 버튼 안은 면이 있어 척추가 이미 끊긴 자리다. 앱에서 가운데 정렬은 여기뿐이다.
        BasicText(label, style = Type.Label20.copy(color = content, textAlign = TextAlign.Center))
    }
}

/**
 * 보조 버튼. PrimaryAction 과 같은 골격에서 면을 비우고 테두리를 준다. 흰 면 전용.
 *
 * @param leading 글자 앞 그림(예: [QrGlyph]). 글자 색을 받아 같은 색으로 그린다 — 그림만으로 뜻을 전하지 않는다(글자가 말한다).
 */
@Composable
fun SecondaryAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable (color: Color) -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Dim.touchMin)
            .clip(RoundedCornerShape(Dim.radiusButton))
            .background(if (pressed) PressedLight else Paper)
            .border(BorderStroke(Dim.borderAction, InkSecondary), RoundedCornerShape(Dim.radiusButton))
            .clickable(interactionSource = source, indication = null, role = Role.Button) { onClick() }
            .padding(vertical = Dim.padButtonV, horizontal = Dim.padButtonH),
        contentAlignment = Alignment.Center,
    ) {
        if (leading == null) {
            BasicText(label, style = Type.Label20.copy(color = Ink, textAlign = TextAlign.Center))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                leading(Ink)
                Spacer(Modifier.width(Dim.badgeGap))
                BasicText(label, style = Type.Label20.copy(color = Ink, textAlign = TextAlign.Center))
            }
        }
    }
}

/**
 * 텍스트 링크. 터치는 전폭, 글자는 좌측 거터 정렬.
 *
 * 밑줄은 이 컴포넌트와 RecordRow 의 행 표지에만 존재한다. 색만으로 링크를 알리지 않는다
 * (KS X 3253 5.3) — 아이콘 없이 조작 가능성을 전하는 유일한 타이포그래피 수단이다.
 * 독립 액션은 18/700, 행 안의 표지("자세히 보기", RecordRow)는 18/400 — 역할이 다르다.
 *
 * 위험한 보조 액션의 글자를 작게 만들지 않는다(18sp 유지).
 * 약하게 만드는 수단은 색과 위치일 뿐 크기가 아니다.
 *
 * 눌림은 전폭 면색 교체로 보인다(PressedLight / OnDangerPressedText / OnCautionPressedText).
 * 60dp 전폭 영역이 눌렸는지 안 보이면 고령 사용자는 다시 누르고, 🟡에서 두 번째 탭은 곧 링크 열기다.
 *
 * @param onClickLabel TalkBack 이 "두 번 탭하여 {label}" 로 읽는 다음 행동 예고.
 *   "그래도 열기"처럼 라벨만으로 결과를 모르는 액션에 준다(APP_WRITING ① 의 음성판).
 */
@Composable
fun TextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    surface: ActionSurface = ActionSurface.Paper,
    onClickLabel: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressedFace = when (surface) {
        ActionSurface.Paper -> PressedLight
        ActionSurface.Danger -> OnDangerPressedText
        ActionSurface.Caution -> OnCautionPressedText
    }
    Box(
        modifier = modifier
            // 넓은 화면에서는 눌림 면·터치 영역이 본문 열 + 양옆 20dp 안에 선다(RecordRow 와 같은 규칙). 폰에서는 gutterExtra = 0.
            .padding(horizontal = Dim.gutterExtra)
            .fillMaxWidth()
            .tapTarget()
            .background(if (pressed) pressedFace else Color.Transparent)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClickLabel = onClickLabel,
            ) { onClick() }
            .padding(horizontal = Dim.gutterMin),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(
            label,
            style = Type.Body18B.copy(
                color = when (surface) {
                    ActionSurface.Danger -> OnDangerSecondary
                    ActionSurface.Caution -> InkOnCaution
                    ActionSurface.Paper -> Ink
                },
                textDecoration = TextDecoration.Underline,
            ),
        )
    }
}
