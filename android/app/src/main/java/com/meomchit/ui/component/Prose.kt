package com.meomchit.ui.component

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow

/**
 * 산문용 텍스트 — **어절 안에서는 절대 줄이 꺾이지 않는다.**
 *
 * `LineBreak.WordBreak.Phrase` 만으로는 부족했다(2026-09-09 실측): 본문은 대체로 어절에서 꺾였지만
 * 리드는 "열리 / 지 않아요", 글꼴 200% 제목은 "위 / 험한"으로 잘렸다 — ICU 의 한국어 phrase 규칙은
 * 어절 보존을 보장하지 않는다. 그래서 공백이 아닌 인접 글자 사이에 WORD JOINER(U+2060)를 넣는다.
 * UAX #14 의 WJ 는 앞뒤 어디서도 줄을 못 끊게 하는 글자라 Minikin 이 그대로 따른다.
 * 어절이 한 줄 폭을 넘으면 그때만 강제로 잘리므로 글꼴 200% 에서도 넘치지 않는다.
 *
 * 쓰는 곳: 제목·리드·본문·근거·안내 문장. **쓰지 않는 곳**: 버튼 라벨(줄바꿈이 없다), 주소·확인 번호
 * (어디서든 꺾여야 한다), 숫자 조판(AnnotatedString). U+2060 은 폭 0·소리 없음이라 TalkBack 이 그대로 읽는다.
 * uiautomator 텍스트에는 들어가므로 개발용 스크립트가 글자를 찾을 때는 지우고 비교한다.
 */
@Composable
fun Prose(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    // 자간이 있는 스타일(워드마크)에는 넣지 않는다 — 보이지 않는 글자에도 자간이 붙어 "멈 칫"이 된다(2026-09-09 실측).
    val shown = if (style.letterSpacing.value == 0f) text.keepAll() else text
    BasicText(shown, modifier, style = style, maxLines = maxLines, overflow = overflow)
}

private const val WORD_JOINER = '⁠'

/** 공백이 아닌 인접 두 글자 사이마다 WORD JOINER. 이미 들어 있으면 그대로. */
fun String.keepAll(): String {
    if (isEmpty() || indexOf(WORD_JOINER) >= 0) return this
    val sb = StringBuilder(length * 2)
    var prev: Char? = null
    for (c in this) {
        if (prev != null && !prev.isWhitespace() && !c.isWhitespace()) sb.append(WORD_JOINER)
        sb.append(c)
        prev = c
    }
    return sb.toString()
}
