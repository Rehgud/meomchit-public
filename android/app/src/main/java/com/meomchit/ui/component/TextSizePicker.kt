package com.meomchit.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Paper
import com.meomchit.ui.theme.PressedDark
import com.meomchit.ui.theme.PressedLight
import com.meomchit.ui.theme.TextSize
import com.meomchit.ui.theme.Type

/**
 * "글자 크기" 선택. 홈 맨 아래 카드의 "글자 크기 보통 ›" 줄을 누르면 열리는 화면에 산다(2026-10-25 개편 — 홈이 너무
 * 길어 한 줄로 접었다). 톱니바퀴 아이콘 뒤에 숨기지 않는다 — 고령 사용자에게 아이콘 뒤의 설정은 없는 설정이다.
 * 화면 제목이 "글자 크기"라 여기에는 제목이 없다.
 *
 * 형태는 보조 버튼(SecondaryAction)의 골격이다: 60dp 이상, 테두리 1.5dp, 리플 없음.
 * 고른 것은 먹 면 + 흰 글자 — 이 시스템에서 "지금 이것"은 색이 아니라 면의 반전으로 말한다.
 * 라벨은 각 버튼 안에서도 그 크기로 보이지 않는다(전부 Label20) — 누르면 화면 전체가 바뀌므로
 * 미리보기는 화면 자체다. 버튼 안에서 크기를 흉내 내면 20sp 보다 작은 글자를 만들게 된다.
 *
 * TalkBack: 라디오 버튼 역할 + 선택 상태 → "선택됨, 보통, 라디오 버튼".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextSizePicker(
    current: TextSize,
    onSelect: (TextSize) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Prose(
            "고르면 바로 바뀌어요. 다음에 열어도 그대로예요.",
            style = Type.Body18.copy(color = InkSecondary),
        )
        Spacer(Modifier.height(Dim.gapTight))
        FlowRow(
            Modifier.fillMaxWidth(),
            // 컨트롤 사이 8dp 이상 — KS X 3253 6.5 a) 오터치 방지
            horizontalArrangement = Arrangement.spacedBy(Dim.badgeGap),
            verticalArrangement = Arrangement.spacedBy(Dim.badgeGap),
        ) {
            TextSize.entries.forEach { size ->
                SizeOption(size.label, selected = size == current) { onSelect(size) }
            }
        }
    }
}

@Composable
private fun SizeOption(label: String, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val face = when {
        selected && pressed -> PressedDark
        selected -> Ink
        pressed -> PressedLight
        else -> Paper
    }
    Box(
        Modifier
            .defaultMinSize(minWidth = Dim.touchMin, minHeight = Dim.touchMin)
            .clip(RoundedCornerShape(Dim.radiusButton))
            .background(face)
            .border(BorderStroke(Dim.borderAction, if (selected) Ink else InkSecondary), RoundedCornerShape(Dim.radiusButton))
            .selectable(
                selected = selected,
                interactionSource = source,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = Dim.padButtonH, vertical = Dim.padRow),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = Type.Label20.copy(color = if (selected) Paper else Ink, textAlign = TextAlign.Center),
        )
    }
}
