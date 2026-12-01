package com.meomchit.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp

/**
 * QR 코드 그림 — [QR 코드 확인하기] 버튼 글자 옆(2026-10-25 팀장: "글자 옆에 아이콘이라도 하나").
 * 글자가 이미 무엇을 하는지 말하므로 그림은 TalkBack 에서 침묵한다. 아이콘 라이브러리 없이 SignalMark 처럼 직접 그린다.
 *
 * 9×9 칸 격자: 세 모서리에 위치 표지(테두리 + 가운데 점), 오른쪽 아래에 점 몇 개 — 실제 QR 코드의 생김새 그대로라
 * 처음 보는 사람도 "그 네모 무늬"로 알아본다.
 */
@Composable
fun QrGlyph(size: Dp, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val m = this.size.minDimension / 9f
        finder(0f, 0f, m, color)
        finder(6f * m, 0f, m, color)
        finder(0f, 6f * m, m, color)
        for ((x, y) in listOf(5 to 5, 7 to 5, 6 to 6, 5 to 7, 8 to 7, 7 to 8)) {
            drawRect(color, Offset(x * m, y * m), Size(m, m))
        }
    }
}

/** 위치 표지 한 개 — 3칸 테두리 + 가운데 1칸 점. */
private fun DrawScope.finder(x: Float, y: Float, m: Float, color: Color) {
    val stroke = m * 0.8f
    drawRect(color, Offset(x + stroke / 2, y + stroke / 2), Size(3 * m - stroke, 3 * m - stroke), style = Stroke(stroke))
    drawRect(color, Offset(x + m, y + m), Size(m, m))
}
