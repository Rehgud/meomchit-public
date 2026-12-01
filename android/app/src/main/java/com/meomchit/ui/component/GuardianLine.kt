package com.meomchit.ui.component

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Type

/**
 * "**김보호** 님과 연결되어 있어요." — 홈의 세 헤더가 전부 이걸 쓴다.
 *
 * 2026-09-08 검수 전에는 연결됨 헤더는 이름을 굵게, 관문 헤더는 전부 회색으로 같은 문장을
 * 다르게 그렸고, 문장이 아니라 서식 칸("연결됨")이었다. 소리 내어 읽히는 문장으로 바꿨다
 * (APP_WRITING ⑤). 목록 메타의 짧은 꼬리표("차단됨")는 이 규칙의 예외로 남긴다(3절).
 */
@Composable
fun GuardianLine(
    name: String,
    modifier: Modifier = Modifier,
    /** 보호자 홈은 " 님 휴대폰과 연결되어 있어요." — 이름만 굵고 꼬리는 화면이 정한다. */
    tail: String = " 님과 연결되어 있어요.",
) {
    BasicText(
        buildAnnotatedString {
            withStyle(SpanStyle(color = Ink, fontWeight = FontWeight.W700)) { append(name) }
            append(tail)
        },
        modifier,
        style = Type.Body18.copy(color = InkSecondary),
    )
}
