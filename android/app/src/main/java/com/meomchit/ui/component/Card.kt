package com.meomchit.ui.component

import androidx.compose.runtime.getValue
import com.meomchit.ui.theme.RuleStructural
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Paper
import com.meomchit.ui.theme.PressedLight
import com.meomchit.ui.theme.Type

/**
 * 카드 — 바탕(canvas) 위 둥근 종이 면. 홈을 구획으로 나눈다(2026-10-25 개편, DESIGN 4절 "카드").
 *
 * 처음 홈은 흰 종이 한 장에 홈(groove) 띠로 구역을 나눴는데, 팀원들이 "너무 단순하고 올드하다"고 했고 팀장은 원인을
 * "한 화면에 스크롤로 이어져 있는 것"으로 봤다. 카드는 묶음 하나 = 질문 하나다: 지금 안전한가 / 오늘 몇 건 / QR 코드 / 최근 검사.
 * 그림자는 없다 — 노안에서 경계를 흐린다. 경계는 바탕과의 면 차이(1.12:1)뿐이고, 그건 정보가 아니라 묶음이다(Color.kt canvas).
 *
 * @param padded false 면 안쪽 여백을 호출부가 정한다 — 목록 행·이동 행은 눌림 면이 카드 끝까지 칠해져야 해서 행이 여백을 갖는다.
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    padded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .padding(horizontal = Dim.cardSide)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dim.radiusCard))
            .background(Paper)
            .then(if (padded) Modifier.padding(Dim.cardPad) else Modifier),
        content = content,
    )
}

/** 카드의 이름("오늘", "최근 검사"). TalkBack 에서 제목으로 읽혀 카드 사이를 건너뛸 수 있다. */
@Composable
fun CardTitle(text: String, modifier: Modifier = Modifier) {
    Prose(text, modifier.semantics { heading() }, style = Type.Label20.copy(color = Ink))
}

/**
 * 카드 안 이동 한 줄 — "검사 기록 전체 보기 ›", "글자 크기 보통 ›". 행 전체가 눌리고(60dp 이상) 눌림은 면이 바뀐다.
 *
 * 누를 수 있다는 표지는 **글자가 먼저** 말한다(동사로 끝나는 이름 — "전체 보기"). "›"는 토스·은행 앱이 같은 자리에 두는
 * 보조 표지라 겹쳐 둔다(DESIGN 4절 — 기호만으로는 알리지 않는다).
 */
@Composable
fun NavRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Dim.touchMin)
            .background(if (pressed) PressedLight else Color.Transparent)
            .clickable(interactionSource = source, indication = null, role = Role.Button) { onClick() }
            .padding(horizontal = Dim.cardPad, vertical = Dim.badgeGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Prose(label, Modifier.weight(1f), style = Type.Body18B.copy(color = Ink))
        if (value != null) {
            Spacer(Modifier.width(Dim.badgeGap))
            BasicText(value, style = Type.Body18.copy(color = InkSecondary))
        }
        Spacer(Modifier.width(Dim.badgeGap))
        BasicText("›", style = Type.Label20.copy(color = InkSecondary))
    }
}

/**
 * 홈에서 들어간 화면(검사 기록 전체·글자 크기)의 머리 — "‹ 뒤로" + 제목. 시스템 뒤로가기도 같은 일을 한다.
 * "‹" 만 두지 않고 "뒤로"라고 쓴다 — 고령 사용자에게는 학습된 기호보다 낱말이 확실하다.
 */
@Composable
fun SubPageHeader(title: String, onBack: () -> Unit) {
    BackHandler { onBack() }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .padding(horizontal = Dim.cardSide)
                .defaultMinSize(minWidth = Dim.touchMin, minHeight = Dim.touchMin)
                .clip(RoundedCornerShape(Dim.radiusButton))
                .background(if (pressed) PressedLight else Color.Transparent)
                .clickable(interactionSource = source, indication = null, role = Role.Button) { onBack() }
                .padding(horizontal = Dim.cardPad - Dim.badgeGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText("‹ 뒤로", style = Type.Body18B.copy(color = Ink))
        }
        Spacer(Modifier.height(Dim.badgeGap))
        Prose(
            title,
            Modifier.padding(horizontal = Dim.gutter).semantics { heading() },
            style = Type.Title28.copy(color = Ink),
        )
        Spacer(Modifier.height(Dim.gapBlock))
    }
}

/**
 * 홈에서 들어간 화면의 뼈대 — 머리([SubPageHeader]) + 카드들. 바탕(canvas)은 부르는 쪽이 이미 깔았다.
 * 홈과 같이 아래로 더 있으면 "아래로 내리면 더 있어요"를 띄운다.
 */
@Composable
fun SubPageScaffold(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            Spacer(Modifier.height(Dim.badgeGap))
            SubPageHeader(title, onBack)
            content()
            Spacer(Modifier.height(Dim.screenBottom))
        }
        MoreBelowHint(scroll, color = InkSecondary, slack = Dim.screenBottom, rule = RuleStructural)
    }
}

/** 카드와 카드 사이. 카드 바깥 좌우 여백과 같은 값이라 카드들이 한 격자에 선다. */
@Composable
fun CardGap() = Spacer(Modifier.height(Dim.cardMargin))

/**
 * 신호 전면(S3·S5·G2) 위의 묶음 면 — "이렇게 판단했어요"·차단 정보. 홈 카드와 같은 모양이고 색만 면이 정한다
 * ([SignalSurface.panel]). 위험 면에서는 더 어둡게, 주의 면에서는 더 밝게 칠해 그 위 글자 대비가 **오른다**(Color.kt).
 */
@Composable
fun SignalPanel(color: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .padding(horizontal = Dim.cardSide)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dim.radiusCard))
            .background(color)
            .padding(Dim.cardPad),
        content = content,
    )
}
