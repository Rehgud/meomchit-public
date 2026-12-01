package com.meomchit.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.meomchit.ui.theme.DangerTint
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.SignalDanger
import com.meomchit.ui.theme.Type

/**
 * 색+도형+텍스트 3중 표시의 단위. 마크는 **절대 단독으로 나타나지 않고** 항상 이걸로 감싼다.
 *
 * 색은 도형이 갖고 글자는 먹으로 둔다 — 이러면 색·도형·텍스트 3채널이 각자 제 대비를 갖는다.
 * SignalCaution(3.25:1)·SignalSafe(3.41:1)는 텍스트 4.5:1 미달이라 글자색으로 쓸 수 없다.
 *
 * 면(pill)을 갖는 것은 위험 하나뿐이다. 세 배지를 다 칠하면 신호등이 아니라 무늬가 된다.
 *
 * pill 은 **레이아웃이 아니라 그림**이다(2026-09-08). 처음엔 clip+background+padding 으로
 * 만들었는데, 그 패딩만큼 위험 행의 팔각형이 다른 행의 원·삼각형보다 10dp 밀려
 * SignalMark 가 "폭을 S 로 통일해 정렬선을 지킨다"고 한 것을 배지가 다시 깼다.
 * 지금은 도형·판정어가 모든 행에서 같은 x 에 서고, tint 만 여백으로 10dp 걸쳐 나간다.
 * 높이도 안 키우므로 위험 행만 높아지는 것을 막던 badgeMinH 보정값이 필요 없어졌다.
 */
@Composable
fun SignalBadge(
    signal: Signal,
    modifier: Modifier = Modifier,
) {
    val isDanger = signal == Signal.DANGER
    val tint = DangerTint   // drawBehind 안에서는 @Composable 색을 읽을 수 없다
    Row(
        modifier = modifier.drawBehind {
            if (isDanger) {
                val padH = Dim.badgePadH.toPx()
                val padV = Dim.badgePadV.toPx()
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(-padH, -padV),
                    size = Size(size.width + padH * 2, size.height + padV * 2),
                    cornerRadius = CornerRadius(Dim.radiusBadge.toPx()),
                )
            }
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        SignalMark(signal = signal, size = markSize(Dim.markBadgeSp))
        Spacer(Modifier.width(Dim.badgeGap))
        BasicText(
            // 판정어는 3중 표시의 텍스트 축이지 메타 정보가 아니다. 16sp 로 내리지 않는다.
            text = signal.label,
            style = Type.Body18B.copy(color = if (isDanger) SignalDanger else Ink),
        )
    }
}
