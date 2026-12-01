package com.meomchit.ui.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Type

/**
 * 근거 문장 한 줄 — 불릿 열 + 본문 열.
 *
 * "· $it" 처럼 문자열에 불릿을 박으면 줄바꿈된 둘째 줄이 불릿 밑으로 들어가 불릿이
 * 항목 표지 역할을 잃는다(2026-09-08 warn_caution·fs2 시트 실측). 불릿을 제 열에 두면
 * 둘째 줄이 첫 줄 본문과 같은 x 에서 시작한다. 열 폭은 sp 라 fontScale 을 따라간다.
 *
 * S3(경고)·S4(상세)가 같은 조판을 쓴다 — 같은 문장이 화면마다 다르게 꺾이지 않는다.
 */
@Composable
fun ReasonLine(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val style = Type.Body18.copy(color = color)
    val bulletCol = with(LocalDensity.current) { Dim.bulletColSp.toDp() }
    Row(modifier, verticalAlignment = Alignment.Top) {
        Prose("·", Modifier.width(bulletCol), style = style)
        Prose(text, Modifier.weight(1f), style = style)
    }
}
