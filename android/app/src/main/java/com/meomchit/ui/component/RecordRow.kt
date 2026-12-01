package com.meomchit.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.PressedLight
import com.meomchit.ui.theme.RuleStructural
import com.meomchit.ui.theme.SignalDanger
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.compact
import androidx.compose.ui.graphics.Color

/**
 * 최근 검사 리스트의 한 행. **카드 안에 놓인다**(SectionCard(padded = false)) — 눌림 면·위험 바·구분선이 카드 끝까지 간다.
 *
 * 시각을 우측 정렬 열에 두지 않는다 — 2줄차 맨 앞에 흡수했다.
 * 우측 정렬 열은 fontScale 2.0 에서 반드시 배지와 충돌한다.
 * 레이아웃 트릭이 아니라 정보 구조 변경으로 문제를 없앤다.
 *
 * @param meta "오후 11:05 · 차단됨" 형식. 가운뎃점 앞뒤 공백 1칸.
 * @param showDivider 마지막 행 뒤에는 선을 긋지 않는다.
 */
@Composable
fun RecordRow(
    title: String,
    meta: String,
    signal: Signal,
    modifier: Modifier = Modifier,
    showDivider: Boolean = true,
    onClick: () -> Unit = {},
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val isCompact = compact
    val barWidthPx = with(LocalDensity.current) { Dim.dangerBarW.toPx() }
    val bar = SignalDanger   // drawBehind 안에서는 @Composable 색을 읽을 수 없다

    // 넓은 화면에서 행을 본문 열 안에 세우는 일은 카드가 한다(Dim.cardSide). 행은 카드 폭을 그대로 쓴다.
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = Dim.rowMinH)
                .background(if (pressed) PressedLight else Color.Transparent)
                .drawBehind {
                    if (signal == Signal.DANGER) {
                        drawRect(
                            color = bar,
                            size = Size(barWidthPx, size.height),
                        )
                    }
                }
                .clickable(
                    interactionSource = source,
                    indication = null,
                    role = Role.Button,
                    // 화면의 표지 "자세히 보기"를 음성에서도 잃지 않는다 → "두 번 탭하여 자세히 보기"
                    onClickLabel = "자세히 보기",
                ) { onClick() }
                // 판정어가 contentDescription 의 **첫 토큰**이어야 한다.
                // 도형에 clearAndSetSemantics 를 걸었으므로 여기서 읽어주지 않으면
                // TalkBack 사용자는 위험/안전을 전혀 듣지 못한다.
                .semantics(mergeDescendants = true) {
                    contentDescription = "${signal.label}. $title. $meta"
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 위험 행만 카드 왼쪽 끝에 세로 바. 카드 여백 밖에 나가는 유일한 의도된 예외다.
            // Row 안에서 fillMaxHeight() 는 늘어나지 않으므로(교차축 정렬이 Center)
            // 바는 자리만 차지하고 실제 그리기는 행 전체에 drawBehind 로 한다.
            Spacer(Modifier.width(Dim.cardPad))

            if (isCompact) {
                // fontScale 이 크면 배지를 제목 위로 올리고 전부 좌측 정렬선에 세운다.
                Column(
                    Modifier
                        .weight(1f)
                        .padding(top = Dim.padRow, bottom = Dim.padRow, end = Dim.cardPad),
                ) {
                    SignalBadge(signal)
                    Spacer(Modifier.height(Dim.gapTight))
                    RowTexts(title, meta, maxLines = 3)
                }
            } else {
                Column(
                    Modifier
                        .weight(1f)
                        .padding(vertical = Dim.padRow),
                ) { RowTexts(title, meta, maxLines = 2) }
                Spacer(Modifier.width(Dim.gapTight))
                SignalBadge(signal, Modifier.padding(end = Dim.cardPad))
            }
        }
        if (showDivider) {
            // 좌 20dp 인셋 / 우 카드 끝. 국내 은행 앱·iOS 리스트의 실제 관례이고, "여기가 목록이다"를 전한다.
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = Dim.cardPad)
                    .height(Dim.ruleThin)
                    .background(RuleStructural)
            )
        }
    }
}

@Composable
private fun RowTexts(title: String, meta: String, maxLines: Int) {
    Column(verticalArrangement = Arrangement.Top) {
        BasicText(
            title,
            style = Type.Label20.copy(color = Ink),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Dim.badgeGap))
        BasicText(meta, style = Type.Caption16.copy(color = InkSecondary))
        Spacer(Modifier.height(Dim.badgeGap))
        // 이 행이 눌린다는 것을 알리는 유일한 장치.
        // 아이콘(>) 대신 글자를 쓴다 — 고령 사용자에게는 학습된 기호보다 문장이 확실하다.
        // 밑줄은 이 시스템에서 "누를 수 있음"의 표시이고 TextAction 과 같은 규칙이다.
        // 행 전체가 터치 영역이므로 이 글자는 표지일 뿐 별도 클릭 대상이 아니다.
        //
        // 굵기는 400 이다(2026-09-08). 700 이면 한 행에 굵은 검정 줄이 두 개(제목·표지)가 되어
        // 정작 정보(시각·차단됨)가 제일 약해지고, fs2 에서는 목록이 링크 목록처럼 읽혔다.
        // "누를 수 있음"의 신호는 밑줄이지 굵기가 아니다.
        BasicText(
            "자세히 보기",
            style = Type.Body18.copy(color = Ink, textDecoration = TextDecoration.Underline),
        )
    }
}
