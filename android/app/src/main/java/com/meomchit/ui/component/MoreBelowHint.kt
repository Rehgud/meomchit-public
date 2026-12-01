package com.meomchit.ui.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Type

/**
 * 고정 액션 영역 바로 위에 붙는 "아래로 내리면 더 있어요" 한 줄.
 * 스크롤이 더 남아 있을 때만 그리고, 끝까지 내리면 사라진다.
 *
 * 글꼴 200% 에서 스크롤 영역이 고정 액션 선에 글줄을 반 토막으로 잘라 두는데(2026-09-08
 * warn_danger_true_fs2·block_fs2 실측), 고령 사용자는 반 잘린 글줄을 스크롤 신호가 아니라
 * 고장으로 읽는다. 화살표가 아니라 글자로 말한다 — 학습된 기호보다 문장이 확실하다(RecordRow 와 같은 규칙).
 *
 * **잘린 글줄과 이 문장 사이를 띄운다**(2026-09-27). 세로가 낮은 화면(Z Fold8 커버 16:10·펼침 가로)에서
 * 잘린 글줄의 윗부분이 이 문장에 바로 붙어 두 줄이 겹쳐 찍힌 것처럼 보였다. 처음엔 그 자리를 면 색으로
 * 흐렸는데(페이드), 흐린 띠에 걸린 "자세히 보기"·"괜찮아요"가 **비활성으로 보였다** — DESIGN 1절이 금지한
 * 바로 그 모양이다. 그리고 32dp 는 큰 글씨 한 줄보다 짧아 잘린 획이 그대로 붙었다(검토 워크플로 5명이 잡음).
 * 그래서 흐리지 않고 [Dim.badgeGap] 만큼 띄운다. 잘린 줄은 잘린 채로 두고 이 문장이 설명한다.
 *
 * @param rule 떠 있을 때 위에 그을 선의 색. 고정 영역이 없는 홈에서만 준다.
 * @param inset 왼쪽 정렬선. 화면에서는 거터, 시트 안에서는 시트 여백 — 같은 면의 다른 글자와 줄을 맞춘다.
 * @param slack 스크롤 끝의 빈 여백(각 화면의 마지막 Spacer). 남은 스크롤이 이보다 작으면 "더 있어요"가
 *   거짓이다 — 내려 봐야 여백뿐이라 사용자가 표지를 믿지 않게 된다(2026-09-08 재촬영에서 실제로 났다).
 */
@Composable
fun MoreBelowHint(
    scroll: ScrollState,
    color: Color,
    modifier: Modifier = Modifier,
    inset: Dp = Dim.gutter,
    slack: Dp = Dim.gapScreen,
    rule: Color? = null,
) {
    // 이 줄이 떠 있으면 그만큼 스크롤 영역이 줄어 maxValue 가 **그 높이만큼** 는다. 그래서 떠 있는 동안 **실제로 잰**
    // 자기 높이를 빼고 판단한다 — 그러면 떠 있을 때도 숨어 있을 때도 조건이 "표지 없을 때 남은 내용 > slack" 하나라
    // 상태가 한 번에 정해진다. 2026-09-27 에 두 번 틀렸다: 안 빼면 여백뿐인데도 자기 높이로 스스로를 살려 뒀고,
    // 줄 높이(24sp)로 **어림해** 빼면 실제(Trim 이라 약 19sp)와 5dp 어긋나 그 틈에서 매 프레임 켜졌다 꺼졌다
    // (Ultra 펼침에서 가만히 있는 화면이 초당 60프레임을 그렸다 — gfxinfo 로 재현).
    val slackPx = with(LocalDensity.current) { slack.toPx() }
    var selfPx by remember { mutableIntStateOf(0) }   // 지금 떠 있는 이 줄의 실제 높이. 숨어 있으면 0
    // derivedStateOf — 스크롤 프레임마다 재구성하지 않고 보일지 말지가 바뀔 때만. maxValue 는 첫 측정 전 Int.MAX 라
    // 그대로 두면 내용이 다 들어가는 화면에서도 첫 프레임에 한 번 번쩍였다(2026-09-27 코드리뷰).
    val show by remember(scroll, slackPx) {
        derivedStateOf { scroll.maxValue != Int.MAX_VALUE && scroll.maxValue - scroll.value - selfPx > slackPx }
    }
    if (!show) return
    Column(modifier.onSizeChanged { selfPx = it.height }) {
        // 고정 영역이 없는 화면(홈)에서는 스크롤이 잘리는 자리에 선을 긋는다 — 잘린 줄이 이 문장에 붙어 겹쳐 보이지 않게.
        // 고정 영역이 있는 화면은 호출부가 이 줄 위에 이미 선을 둔다.
        if (rule != null) Box(Modifier.fillMaxWidth().height(Dim.ruleThin).background(rule))
        Prose(
            "아래로 내리면 더 있어요",
            Modifier.padding(horizontal = inset, vertical = Dim.badgeGap),
            style = Type.Caption16.copy(color = color),
        )
    }
    DisposableEffect(Unit) { onDispose { selfPx = 0 } }
}
