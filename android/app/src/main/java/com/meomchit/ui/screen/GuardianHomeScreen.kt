package com.meomchit.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.meomchit.policy.ProtectionGate
import com.meomchit.ui.component.MoreBelowHint
import com.meomchit.ui.component.GateFeedback
import com.meomchit.ui.component.Prose
import com.meomchit.ui.component.GuardianLine
import com.meomchit.ui.component.ProtectionOffHeader
import com.meomchit.ui.component.RecordRow
import com.meomchit.ui.component.Signal
import com.meomchit.ui.component.SignalMark
import com.meomchit.ui.component.TextSizePicker
import com.meomchit.ui.component.label
import com.meomchit.ui.component.statusMarkSize
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.RuleStructural
import com.meomchit.ui.theme.TextSize
import com.meomchit.ui.theme.Type
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.meomchit.ui.component.CardGap
import com.meomchit.ui.component.CardTitle
import com.meomchit.ui.component.NavRow
import com.meomchit.ui.component.SectionCard
import com.meomchit.ui.component.SubPageScaffold
import com.meomchit.ui.theme.Canvas

/** G1 목록 한 행 — 화면용 모델. 원본은 [com.meomchit.history.GuardianAlertEntity]. */
data class GuardianAlertRow(
    val id: String,
    val title: String,
    val meta: String,
    val signal: Signal,
    /** 아직 결정을 기다리는 건인가(OPEN 이고 정책에도 아직 없음). */
    val needsAction: Boolean,
)

/**
 * G1 — 보호자 홈. S2 와 같은 골격(바탕에 상태의 답 → 카드: 받은 알림 3건 → 글자 크기 한 줄). 통계 카드는 없다 —
 * 건수가 헤드라인에 들어가서 숫자 칸을 두면 같은 말 두 번이다(APP_WRITING ③).
 * 알림이 3건을 넘으면 [받은 알림 전체 보기]로 들어간다(2026-10-25 개편 — 홈이 아래로 길게 이어지던 것을 접었다).
 *
 * **"보호 중"을 쓰지 않는다.** 상대 휴대폰의 보호 상태를 알 방법이 계약에 없다.
 * 모르는 것을 아는 척하지 않는다(APP_WRITING 0절-1). 헤드라인은 S2 처럼 **결과**로 답한다.
 *
 * 헤드라인 네 갈래(순서대로): 알림 관문 막힘 → 미연결 → 🔴 확인 필요 있음 → 🟡 있음 → 조용.
 * 도형은 판정에만 붙는다(DESIGN 3절). 🟡 문장에는 판정어가 없으므로 contentDescription 에 "주의."를 앞세운다.
 */
@Composable
fun GuardianHomeScreen(
    childName: String?,
    alerts: List<GuardianAlertRow>,
    serverUnavailable: Boolean,
    loading: Boolean,
    missingNotification: Boolean,
    gateFeedback: GateFeedback?,
    onEnableNotification: () -> Unit,
    onOpen: (GuardianAlertRow) -> Unit,
    textSize: TextSize?,
    onTextSize: (TextSize) -> Unit,
) {
    val dangerOpen = alerts.count { it.needsAction && it.signal == Signal.DANGER }
    val cautionOpen = alerts.count { it.needsAction && it.signal == Signal.CAUTION }
    var page by rememberSaveable { mutableStateOf(GuardianPage.MAIN) }
    val scroll = rememberScrollState()

    Box(Modifier.fillMaxSize().background(Canvas)) {
        when (page) {
            GuardianPage.ALERTS -> SubPageScaffold("받은 알림", onBack = { page = GuardianPage.MAIN }) {
                SectionCard(padded = false) { AlertRows(alerts, onOpen) }
            }
            GuardianPage.TEXT_SIZE -> SubPageScaffold("글자 크기", onBack = { page = GuardianPage.MAIN }) {
                SectionCard { TextSizePicker(textSize ?: TextSize.NORMAL, onTextSize) }
            }
            GuardianPage.MAIN -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
                Column(Modifier.weight(1f).verticalScroll(scroll)) {
                    Spacer(Modifier.height(Dim.screenTop))
                    BasicText("멈칫", Modifier.padding(horizontal = Dim.gutter), style = Type.Wordmark18.copy(color = InkSecondary))
                    Spacer(Modifier.height(Dim.gapSection))

                    // 답 — 지금 확인할 것이 있나(S2 처럼 카드 밖 바탕에 선다)
                    Column(Modifier.padding(horizontal = Dim.gutter)) {
                        when {
                            missingNotification ->
                                ProtectionOffHeader(
                                    ProtectionGate.NOTIFICATION, guardianName = null, feedback = gateFeedback,
                                    onEnable = onEnableNotification, forGuardian = true,
                                )
                            childName == null -> {
                                Prose("아직 연결된 휴대폰이 없어요", style = Type.Title28.copy(color = Ink))
                                Spacer(Modifier.height(Dim.gapTight))
                                Prose("가족 휴대폰과 연결하면 위험한 문자가 올 때 알려드려요.", style = Type.Body18.copy(color = InkSecondary))
                            }
                            dangerOpen > 0 -> Headline(Signal.DANGER, childName, dangerOpen, "위험한 문자")
                            cautionOpen > 0 -> Headline(Signal.CAUTION, childName, cautionOpen, "확인이 필요한 문자")
                            else -> {
                                Prose("확인할 알림이 없어요", style = Type.Hero36.copy(color = Ink))
                                Spacer(Modifier.height(Dim.gapTight))
                                Prose("위험한 문자가 오면 바로 알려드려요.", style = Type.Body18.copy(color = Ink))
                                Spacer(Modifier.height(Dim.gapTight))
                                GuardianLine(childName, tail = " 님 휴대폰과 연결되어 있어요.")
                            }
                        }
                        if (serverUnavailable && childName != null) {
                            Spacer(Modifier.height(Dim.gapBlock))
                            Prose("지금은 새 알림을 받아오지 못했어요.", style = Type.Body18.copy(color = Ink))
                            Prose("지금까지 받은 알림만 보여드려요.", style = Type.Body18.copy(color = InkSecondary))
                        }
                    }

                    // 받은 알림 — 3건까지
                    Spacer(Modifier.height(Dim.gapSection))
                    SectionCard(padded = false) {
                        CardTitle("받은 알림", Modifier.padding(start = Dim.cardPad, end = Dim.cardPad, top = Dim.cardPad))
                        if (alerts.isEmpty()) {
                            Column(Modifier.padding(Dim.cardPad)) {
                                if (loading) {
                                    Prose("알림을 불러오고 있어요.", style = Type.Body18.copy(color = InkSecondary))
                                } else {
                                    Prose("아직 받은 알림이 없어요", style = Type.Body18.copy(color = InkSecondary))
                                    Spacer(Modifier.height(Dim.badgeGap))
                                    Prose(
                                        if (childName == null) "가족 휴대폰을 연결하면 여기에 알림이 쌓여요." else "알림이 오면 여기에 쌓여요.",
                                        style = Type.Body18.copy(color = InkSecondary),
                                    )
                                }
                            }
                        } else {
                            AlertRows(alerts.take(HOME_ALERTS), onOpen)
                            if (alerts.size > HOME_ALERTS) {
                                Box(Modifier.fillMaxWidth().padding(start = Dim.cardPad).height(Dim.ruleThin).background(RuleStructural))
                                NavRow("받은 알림 전체 보기", onClick = { page = GuardianPage.ALERTS })
                            }
                        }
                    }

                    if (textSize != null) {
                        CardGap()
                        SectionCard(padded = false) {
                            NavRow("글자 크기", onClick = { page = GuardianPage.TEXT_SIZE }, value = textSize.label)
                        }
                    }
                    Spacer(Modifier.height(Dim.screenBottom))
                }
                // 고정 버튼은 없지만 카드가 화면 아래로 이어진다(S2 와 같은 표지).
                MoreBelowHint(scroll, color = InkSecondary, slack = Dim.screenBottom, rule = RuleStructural)
            }
        }
    }
}

private enum class GuardianPage { MAIN, ALERTS, TEXT_SIZE }

/** 홈 카드에 보이는 알림 수. 위에서부터 최신 — 확인이 필요한 새 알림이 먼저 보인다. */
private const val HOME_ALERTS = 3

@Composable
private fun AlertRows(alerts: List<GuardianAlertRow>, onOpen: (GuardianAlertRow) -> Unit) {
    alerts.forEachIndexed { i, a ->
        RecordRow(title = a.title, meta = a.meta, signal = a.signal, showDivider = i != alerts.lastIndex, onClick = { onOpen(a) })
    }
}

/** 🔴/🟡 헤드라인 — S2 "오늘 위험한 문자가 왔어요"와 같은 뼈대, 주어만 다르다(DESIGN 5절). */
@Composable
private fun Headline(signal: Signal, childName: String, count: Int, what: String) {
    val title = if (count == 1) "$childName 님 휴대폰에 ${what}가 왔어요" else "$childName 님 휴대폰에 ${what}가 ${count}통 왔어요"
    Column {
        SignalMark(signal, statusMarkSize())
        Spacer(Modifier.height(Dim.gapTight))
        Prose(
            title,
            Modifier.semantics { contentDescription = "${signal.label}. $title" },
            style = Type.Hero36.copy(color = Ink),
        )
        Spacer(Modifier.height(Dim.gapTight))
        // "내가 뭘 해야 하나"의 답(APP_WRITING ⑤ 예고).
        Prose("아래 알림을 눌러 차단할 수 있어요.", style = Type.Body18.copy(color = Ink))
    }
}
