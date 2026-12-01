package com.meomchit.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.meomchit.ui.component.PrimaryAction
import com.meomchit.ui.component.Prose
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Paper
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.compactHeight

/**
 * QR 코드 속 링크를 확인하는 동안. 판정이 나오면 같은 자리에 S3(🔴·🟡·🟢)가 뜬다 — 처음 보는 주소는 2~5초, 길어도 8초
 * (서버 예산. 넘기면 이 휴대폰에서만 판정한다).
 *
 * 도는 표시는 두지 않는다(DESIGN 4절 애니메이션 최소). 제목이 지금 하는 일을 말하고, [닫기]가 그만두는 출구다.
 * 판정 전이라 신호 도형·색이 없는 흰 면이다. 머리 여백은 S3([com.meomchit.ui.component.HeroHeading])와 같다.
 */
@Composable
fun CheckingScreen(onClose: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Paper)
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(if (compactHeight) Dim.screenTop else Dim.screenTopFull))
            BasicText("멈칫", Modifier.padding(horizontal = Dim.gutter), style = Type.Wordmark18.copy(color = InkSecondary))
            Spacer(Modifier.height(if (compactHeight) Dim.gapTight else Dim.gapSection))
            Prose(
                "QR 코드 속 링크를 확인하고 있어요",
                Modifier.padding(horizontal = Dim.gutter),
                style = Type.Hero36.copy(color = Ink),
            )
            Spacer(Modifier.height(Dim.gapTight))
            Prose(
                "잠시만 기다려 주세요.",
                Modifier.padding(horizontal = Dim.gutter),
                style = Type.Lead22.copy(color = InkSecondary),
            )
            Spacer(Modifier.height(Dim.gapScreen))
        }
        PrimaryAction("닫기", onClose, Modifier.padding(horizontal = Dim.gutter))
        Spacer(Modifier.height(Dim.screenBottom))
    }
}
