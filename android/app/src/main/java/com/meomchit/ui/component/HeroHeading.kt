package com.meomchit.ui.component

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.compactHeight
import com.meomchit.ui.theme.heroBesideTitle

/**
 * 전면 경고 화면(S3·S5·G2)의 머리 — 위 여백 · 워드마크 · 신호 도형 · 판정 제목. 세 화면이 같은 모양이라 여기 하나로 모았다
 * (낮은 화면 여백 규칙을 세 파일에 붙여 두었더니 셋이 따로 놀 뻔했다 — 2026-09-27 코드리뷰).
 *
 * 보통은 도형 위·제목 아래로 쌓는다. **가로로 넓고 세로가 빠듯한 화면**(Z Fold8 펼침 4:3 가로, 커버를 돌린 가로,
 * 폰 가로)에서는 도형을 제목 왼쪽에 둔다 — 도형 한 줄과 그 아래 간격(≈88dp)을 아껴 요약·첫 근거가 첫 화면에
 * 들어온다(2026-09-27: 커버 가로에서 요약이, Fold8 펼침 480dpi 에서 첫 근거가 첫 화면 밖이었다).
 * 좁은 세로 화면에서 옆에 두면 제목 폭이 줄어 줄 수만 늘어나므로 가로일 때만이다.
 *
 * 판정어("위험"/"주의")는 제목의 semantics 가 앞에 붙여 읽는다 — [SignalMark] 가 TalkBack 에서 침묵하기 때문이다.
 */
@Composable
fun HeroHeading(signal: Signal, title: String, color: Color, inverted: Boolean, wordmarkColor: Color) {
    // 낮은 화면일수록 머리 여백을 줄여 판정 제목·요약이 첫 화면에 들어오게 한다. 도형이 제목 옆에 서는 가로 화면이 가장 빠듯하다
    // (커버 가로에서 G2 요약이 첫 화면 끝에 반쯤 잘렸다 — 2026-09-27 검토).
    Spacer(Modifier.height(when { heroBesideTitle -> Dim.gapTight; compactHeight -> Dim.screenTop; else -> Dim.screenTopFull }))
    BasicText("멈칫", Modifier.padding(horizontal = Dim.gutter), style = Type.Wordmark18.copy(color = wordmarkColor))
    Spacer(Modifier.height(if (compactHeight) Dim.gapTight else Dim.gapSection))

    val titleText = @Composable { m: Modifier ->
        Prose(
            title,
            m.semantics { contentDescription = "${signal.label}. $title" },
            style = Type.Hero36.copy(color = color),
        )
    }
    if (heroBesideTitle) {
        Row(Modifier.padding(horizontal = Dim.gutter), verticalAlignment = Alignment.CenterVertically) {
            SignalMark(signal, heroMarkSize(), inverted = inverted)
            Spacer(Modifier.width(Dim.gapTight))
            titleText(Modifier.weight(1f))
        }
    } else {
        // 색 + 도형 + 텍스트 3중. 흑백에서도 팔각형/삼각형/원으로 갈린다(KS X 3253 5.3).
        SignalMark(signal, heroMarkSize(), Modifier.padding(horizontal = Dim.gutter), inverted = inverted)
        Spacer(Modifier.height(Dim.gapBlock))
        titleText(Modifier.padding(horizontal = Dim.gutter))
    }
}
