package com.meomchit.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Type

/**
 * 라벨(Caption16) 위, 값 아래. 라벨↔값 간격은 badgeGap(8dp) 하나다.
 *
 * 라벨·값은 반드시 두 개의 Text 로 분리한다 — Caption16(24sp)과 Body18(27sp)을
 * 한 문단에 넣으면 lineHeight 가 균일 적용되어 렌더가 깨진다.
 *
 * 2026-09-08: 같은 이름의 private 컴포저블이 DetailSheet(8dp)·BlockScreen(0dp)에 따로 있어
 * 같은 정보가 화면마다 다른 리듬으로 조판됐다. 하나로 합쳤다.
 *
 * @param valueStyle 값의 스타일. 차단 화면의 시각처럼 강조가 필요하면 Body18B, 주소처럼 길고
 *   읽어야 하는 값은 Body18(기본) — 긴 URL 은 400 이 읽기 쉽다.
 */
@Composable
fun LabelValue(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    labelColor: Color = InkSecondary,
    valueColor: Color = Ink,
    valueStyle: TextStyle = Type.Body18,
) {
    Column(modifier) {
        BasicText(label, style = Type.Caption16.copy(color = labelColor))
        Spacer(Modifier.height(Dim.badgeGap))
        BasicText(value, style = valueStyle.copy(color = valueColor))
    }
}
