package com.meomchit.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.meomchit.policy.ProtectionGate
import com.meomchit.ui.component.CardGap
import com.meomchit.ui.component.CardTitle
import com.meomchit.ui.component.DetailSheet
import com.meomchit.ui.component.GateFeedback
import com.meomchit.ui.component.GuardianLine
import com.meomchit.ui.component.MoreBelowHint
import com.meomchit.ui.component.NavRow
import com.meomchit.ui.component.PrimaryAction
import com.meomchit.ui.component.Prose
import com.meomchit.ui.component.ProtectionOffHeader
import com.meomchit.ui.component.QrGlyph
import com.meomchit.ui.component.RecordRow
import com.meomchit.ui.component.SecondaryAction
import com.meomchit.ui.component.SectionCard
import com.meomchit.ui.component.Signal
import com.meomchit.ui.component.SignalMark
import com.meomchit.ui.component.SubPageScaffold
import com.meomchit.ui.component.TextSizePicker
import com.meomchit.ui.component.badgeMarkSp
import com.meomchit.ui.component.markSize
import com.meomchit.ui.component.statusMarkSize
import com.meomchit.ui.theme.Canvas
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.RuleStructural
import com.meomchit.ui.theme.SignalDanger
import com.meomchit.ui.theme.TextSize
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.compact

/**
 * 최근 검사 한 건 — **화면용 모델**이다. 저장 형식은 [com.meomchit.history.ScanEntity] 이고
 * 변환은 [ScanRecords.toRecord] 가 한다(③단계).
 */
data class ScanRecord(
    val title: String,
    val meta: String,
    val signal: Signal,
    val url: String? = null,
    val reasons: List<String> = emptyList(),
    /** S4 상세에서만 쓴다. 목록 행에는 나오지 않는다. */
    val redirectChain: List<String> = emptyList(),
    val finalUrl: String? = null,
    val analysisId: String? = null,
    val addressLabel: String = "문자에 있던 주소",
)

/**
 * S2 — 자녀 홈.
 *
 * ## 큰 답 하나 + 카드 네 장 (2026-10-25 개편)
 * 맨 위 바탕에 **답**(지금 안전한가 + 할 일), 그 아래 카드 하나 = 질문 하나: ① 오늘 몇 건 ② QR 코드 확인 ③ 최근 검사 3건 ④ 글자 크기 한 줄.
 * 답을 카드에 넣지 않는 이유: 카드 여백만큼 폭이 줄어 Hero36 이 두세 줄로 꺾였다. 답은 이 화면의 제목이라
 * 바탕 거터(20dp)에 서고, 카드 안 글자(32dp)와 한 단 어긋난다 — iOS 설정·토스의 "큰 제목 + 묶음 목록"과 같은 배치다.
 * 처음엔 흰 종이 한 장에 홈(groove) 띠로 구역을 나눠 아래로 길게 이었다 — 위험 1건인 날 홈이 화면 세 장이었고,
 * 팀원들은 "너무 단순하고 올드하다", 팀장은 원인을 "한 화면에 스크롤로 이어져 있는 것"으로 봤다(토스처럼 구획으로).
 * 그래서 목록은 3건까지만 두고 [검사 기록 전체 보기]로, 한 번 맞추면 끝인 글자 크기는 한 줄로 접어 **들어가는 화면**으로 보냈다.
 * 은행 앱 홈의 순서(상태 → 숫자 → 내역)는 그대로다 — 고령 사용자가 매일 보는 순서라 학습이 필요 없다.
 *
 * ## 홈은 상태가 아니라 **결과**로 답한다 — 초록도, 빨강도
 *
 * 팀장(2026-09-03): *"뭔가 확실한 답이 아니니까 초록색으로 표현하고 서브 설명으로 안전하다고
 * 써주면 좋겠는데."* "보호 중"은 우리가 하는 일이고 사용자가 묻는 건 결과다.
 * 그날 초록은 됐는데 빨강이 안 됐다(2026-09-08 검수) — 위험 1건인 날에도 헤드라인이
 * "보호 중 / 따로 하실 일은 없어요" 였고 붉은 팔각형은 그 아래 통계에서야 나왔다.
 *
 * 그래서 헤드라인이 네 갈래다(순서대로 판정):
 * - 🔴 오늘 위험 1건 이상 → "오늘 위험한 문자가 왔어요" + "그 문자의 링크를 열거나 시키는 대로 하지 마세요."
 * - 🟡 오늘 주의 1건 이상 → "확인이 필요한 문자가 왔어요" + "그 문자의 링크를 열거나 답하기 전에 한 번 더 확인해 주세요."
 *   (2026-10-25: 전에는 🟡 을 세지 않아, 목록에 "주의"가 있는 날에도 "모두 안전해요"·"나머지 문자는 안전했어요"라고 말했다.)
 * - 🟢 오늘 검사 1건 이상 · 위험·주의 0 · 서버 못 닿음 없음 · 미확인 0 → "모두 안전해요"
 * - 그 외(검사 0건, 서버 못 닿는 중, 오늘 한 건이라도 서버 판정을 못 받음) → "보호 중"
 *   확실한 것만 초록으로 말한다. 화면을 붉게·푸르게 칠하지는 않는다 — 전면 배경은 S3 의 것이다.
 *
 * **답은 화면에서 가장 큰 글자다.** 목록 배지(24) < 홈의 답(40) < 전면 경고(96) 세 단계.
 *
 * **이 화면이 답해야 하는 질문은 두 개다: "지금 안전한가" 와 "내가 뭘 해야 하나".**
 * 두 번째의 답이 "아무것도 안 해도 된다"라면 그렇게 말해주고, 버튼이 있는 화면에서는
 * 그 문장을 쓰지 않는다 — "할 일 없어요" 바로 아래 큰 버튼은 모순이다.
 *
 * @param missingGate 지금 보호를 막고 있는 관문 하나. null 이면 전부 통과했다는 뜻이다.
 *   관문이 여럿 막혀 있어도 **하나만** 넘어온다 — 홈에 버튼 세 개를 늘어놓으면
 *   무엇부터 눌러야 하는지 알 수 없다(APP_UX_SPEC S1 "권한을 한 화면에 몰아 요청하지 않는다").
 * @param onConnectGuardian null 이면 [보호자 연결하기] 버튼을 그리지 않는다 — 페어링(⑦) 전까지는
 *   눌러도 아무 일 없는 버튼이 되기 때문이다(Actions.kt "누를 수 없으면 버튼을 감춘다").
 */
@Composable
fun HomeScreen(
    guardianName: String?,
    scannedToday: Int,
    dangerToday: Int,
    records: List<ScanRecord>,
    /** 오늘 🟡 문자 수. 1통이라도 있으면 "모두 안전해요"라고 말하지 않는다. */
    cautionToday: Int = 0,
    missingGate: ProtectionGate? = null,
    serverUnavailable: Boolean = false,
    /** 오늘 중 서버 판정을 못 받은 건수. 1건이라도 있으면 "모두 안전"이라고 말하지 않는다. */
    uncheckedToday: Int = 0,
    /** 그 건들을 지금 서버에 다시 묻는 중인가(ScanPipeline.recheckUnconfirmed). */
    recheckingNow: Boolean = false,
    gateFeedback: GateFeedback? = null,
    onEnableProtection: () -> Unit = {},
    onConnectGuardian: (() -> Unit)? = null,
    /** [QR 코드 확인하기]. null 이면 그 카드를 그리지 않는다(미리보기 등). */
    onScanQr: (() -> Unit)? = null,
    /** 앱 글자 크기. null 이면 그 카드를 그리지 않는다(미리보기 등). */
    textSize: TextSize? = null,
    onTextSize: (TextSize) -> Unit = {},
) {
    // 알림 탭은 홈이 아니라 경고 화면(S3)으로 간다(④). 여기 상세는 목록에서만 열린다.
    var detail by remember { mutableStateOf<ScanRecord?>(null) }
    var page by rememberSaveable { mutableStateOf(HomePage.MAIN) }
    // 들어간 화면에서 돌아오면 보던 자리 그대로 — 홈 스크롤을 화면 바깥에 둔다.
    val scroll = rememberScrollState()

    val allChecked = !serverUnavailable && uncheckedToday == 0
    val status = homeStatusOf(dangerToday, cautionToday, scannedToday, allChecked)
    val headline = Headline(status, dangerToday, cautionToday, scannedToday, allChecked)

    Box(Modifier.fillMaxSize().background(Canvas)) {
        when (page) {
            HomePage.RECORDS -> SubPageScaffold("검사 기록", onBack = { page = HomePage.MAIN }) {
                SectionCard(padded = false) { RecordRows(records) { detail = it } }
            }
            HomePage.TEXT_SIZE -> SubPageScaffold("글자 크기", onBack = { page = HomePage.MAIN }) {
                SectionCard { TextSizePicker(textSize ?: TextSize.NORMAL, onTextSize) }
            }
            HomePage.MAIN -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
                Column(Modifier.weight(1f).verticalScroll(scroll)) {
                    Spacer(Modifier.height(Dim.screenTop))
                    // 워드마크 — 앱 전체에서 유일한 양수 자간
                    Prose(
                        "멈칫",
                        Modifier.padding(horizontal = Dim.gutter),
                        style = Type.Wordmark18.copy(color = InkSecondary),
                    )
                    Spacer(Modifier.height(Dim.gapSection))

                    // 답 — 지금 안전한가. 할 일이 있으면(관문) 그 버튼도 여기
                    Column(Modifier.padding(horizontal = Dim.gutter)) {
                        when {
                            missingGate != null -> ProtectionOffHeader(missingGate, guardianName, gateFeedback, onEnableProtection)
                            guardianName != null -> ConnectedHeader(guardianName, headline)
                            else -> UnconnectedHeader(headline, onConnectGuardian)
                        }
                        if (serverUnavailable) {
                            // 오류가 아니라 축소 동작이므로 경보로 표현하지 않는다 — 경고 아이콘·노란 배너·빨간 점 없음.
                            // 각주(Caption16)가 아니라 본문이다: APP_UX_SPEC 5절이 "특히 중요하다"고 한 상태다.
                            // "앱을 열면 다시 확인해요"는 사실이다 — MainActivity 가 onResume 마다 recheckUnconfirmed 를 부른다.
                            Spacer(Modifier.height(Dim.gapBlock))
                            Prose("지금은 이 휴대폰에서만 검사하고 있어요.", style = Type.Body18.copy(color = Ink))
                            Prose(
                                if (recheckingNow) "지금 다시 확인하고 있어요." else "자세한 확인은 아직 못 했어요. 앱을 열면 다시 확인해요.",
                                style = Type.Body18.copy(color = InkSecondary),
                            )
                        }
                    }

                    // ① 오늘
                    Spacer(Modifier.height(Dim.gapSection))
                    SectionCard {
                        CardTitle("오늘")
                        Spacer(Modifier.height(Dim.gapTight))
                        TodayStats(scannedToday, dangerToday)
                    }

                    if (onScanQr != null) {
                        // ② 문자는 오는 대로 검사하지만 QR 코드는 사용자가 가져와야 확인할 수 있다. 매일 쓰는 것은 아니어도
                        // 첫 화면에 있어야 있는 줄 안다. 기본 버튼이 아니라 테두리 버튼이다: 관문 버튼과 한 화면에 설 수 있고,
                        // 홈의 답(헤드라인)보다 크게 보이면 안 된다.
                        CardGap()
                        SectionCard {
                            CardTitle("QR 코드 확인")
                            Spacer(Modifier.height(Dim.badgeGap))
                            Prose("QR 코드 속 링크도 열기 전에 확인해 드려요.", style = Type.Body18.copy(color = InkSecondary))
                            Spacer(Modifier.height(Dim.gapTight))
                            SecondaryAction("QR 코드 확인하기", onScanQr, leading = { QrGlyph(markSize(badgeMarkSp), it) })
                        }
                    }

                    // ③ 최근 검사 — 3건까지. 나머지는 들어가서 본다.
                    CardGap()
                    SectionCard(padded = false) {
                        CardTitle("최근 검사", Modifier.padding(start = Dim.cardPad, end = Dim.cardPad, top = Dim.cardPad))
                        if (records.isEmpty()) {
                            // 일러스트·아이콘·이모지 없음. 빈 상태를 그림으로 채우지 않는다.
                            // 둘째 줄은 관문을 안다 — 문자 관문이 닫힌 첫 실행 화면에서 "문자가 오면 검사해서"는 거짓이다.
                            Column(Modifier.padding(Dim.cardPad)) {
                                Prose("아직 검사한 문자가 없어요", style = Type.Body18.copy(color = InkSecondary))
                                Spacer(Modifier.height(Dim.badgeGap))
                                Prose(
                                    if (missingGate != null) "문자 검사를 켜면 검사한 문자가 여기에 쌓여요."
                                    else "문자가 오면 검사해서 여기에 모아 둘게요.",
                                    style = Type.Body18.copy(color = InkSecondary),
                                )
                            }
                        } else {
                            RecordRows(records.take(HOME_RECORDS)) { detail = it }
                            if (records.size > HOME_RECORDS) {
                                Box(Modifier.fillMaxWidth().padding(start = Dim.cardPad).height(Dim.ruleThin).background(RuleStructural))
                                NavRow("검사 기록 전체 보기", onClick = { page = HomePage.RECORDS })
                            }
                        }
                    }

                    if (textSize != null) {
                        // ④ 매일 쓰는 것이 아니라 한 번 맞추는 것이라 한 줄로 접는다. 그래도 홈에서 한 번은 보여야 있는 줄 안다.
                        CardGap()
                        SectionCard(padded = false) {
                            NavRow("글자 크기", onClick = { page = HomePage.TEXT_SIZE }, value = textSize.label)
                        }
                    }

                    Spacer(Modifier.height(Dim.screenBottom))
                }
                // 고정 버튼은 없지만 카드가 화면 아래로 이어진다. 낮은 화면(폴드 커버·펼침)에서 첫 화면이 반 잘린 카드에서
                // 끝나면 "여기가 끝"으로 읽혔다(2026-09-27 검토) — 경고 화면과 같은 표지를 둔다.
                MoreBelowHint(scroll, color = InkSecondary, slack = Dim.screenBottom, rule = RuleStructural)
            }
        }

        detail?.let { r ->
            DetailSheet(
                title = r.title,
                signal = r.signal,
                meta = r.meta,
                url = r.url,
                reasons = r.reasons,
                redirectChain = r.redirectChain,
                finalUrl = r.finalUrl,
                analysisId = r.analysisId,
                addressLabel = r.addressLabel,
                onDismiss = { detail = null },
            )
        }
    }
}

/** 홈에서 들어가는 화면. 내비게이션 라이브러리 없이 홈이 직접 바꿔 그린다 — 들어갈 곳이 둘뿐이다. */
private enum class HomePage { MAIN, RECORDS, TEXT_SIZE }

/** 홈 카드에 보이는 최근 검사 수. 넘으면 [검사 기록 전체 보기]. */
private const val HOME_RECORDS = 3

@Composable
private fun RecordRows(records: List<ScanRecord>, onOpen: (ScanRecord) -> Unit) {
    records.forEachIndexed { i, r ->
        RecordRow(title = r.title, meta = r.meta, signal = r.signal, showDivider = i != records.lastIndex, onClick = { onOpen(r) })
    }
}

internal enum class HomeStatus { SAFE, CAUTION, DANGER, NEUTRAL }

/** 홈 헤드라인의 갈래. 순서가 규칙이다 — 🔴 > 🟡 > 🟢(오늘 것을 전부 확인했을 때만) > 보호 중. */
internal fun homeStatusOf(dangerToday: Int, cautionToday: Int, scannedToday: Int, allChecked: Boolean): HomeStatus = when {
    dangerToday > 0 -> HomeStatus.DANGER
    cautionToday > 0 -> HomeStatus.CAUTION
    scannedToday > 0 && allChecked -> HomeStatus.SAFE
    else -> HomeStatus.NEUTRAL
}

/** 헤드라인 블록의 데이터. 문장은 여기서 한 번만 만든다 — 연결됨/미연결 헤더가 같은 것을 쓴다. */
private data class Headline(
    val status: HomeStatus,
    val dangerToday: Int,
    val cautionToday: Int,
    val scannedToday: Int,
    val allChecked: Boolean,
)

/**
 * 홈이 답해야 하는 첫 질문 — **"지금 안전한가".**
 *
 * 색+도형+텍스트 3중은 신호를 말할 때의 규칙이고(KS X 3253 5.3) "보호 중"은 신호가 아니라
 * 상태라 도형을 붙이지 않는다. 판정어는 제목이 품는다("안전해요"/"위험한") — 도형은
 * TalkBack 에서 침묵하므로 제목이 읽는다.
 *
 * @param hasTask 이 화면에 버튼이 있는가. 있으면 "따로 하실 일은 없어요"를 쓰지 않는다.
 */
@Composable
private fun StatusHeadline(h: Headline, hasTask: Boolean) {
    when (h.status) {
        HomeStatus.SAFE -> {
            SignalMark(Signal.SAFE, statusMarkSize())
            Spacer(Modifier.height(Dim.gapTight))
            Prose("모두 안전해요", style = Type.Hero36.copy(color = Ink))
            Spacer(Modifier.height(Dim.gapTight))
            // 부제가 할 일은 **범위를 밝히는 것**이지 결론을 다시 말하는 게 아니다(APP_WRITING ③).
            Prose("오늘 온 문자를 하나씩 다 확인했어요.", style = Type.Body18.copy(color = Ink))
        }
        HomeStatus.DANGER -> {
            SignalMark(Signal.DANGER, statusMarkSize())
            Spacer(Modifier.height(Dim.gapTight))
            Prose(
                if (h.dangerToday == 1) "오늘 위험한 문자가 왔어요" else "오늘 위험한 문자가 ${h.dangerToday}통 왔어요",
                style = Type.Hero36.copy(color = Ink),
            )
            Spacer(Modifier.height(Dim.gapTight))
            // 확인된 위험에는 지시형이 존중이다(APP_WRITING 0절-1). "나머지는 안전"은 확실할 때만 — 🟡 이 섞였으면 아니다.
            val rest = if (h.allChecked && h.cautionToday == 0 && h.scannedToday > h.dangerToday) "\n나머지 문자는 안전했어요." else ""
            // 링크 없는 위험 문자도 있다 — "링크는 열지 마세요"만으로는 그 문자에 할 일이 없다.
            Prose("그 문자의 링크를 열거나 시키는 대로 하지 마세요.$rest", style = Type.Body18.copy(color = Ink))
        }
        HomeStatus.CAUTION -> {
            SignalMark(Signal.CAUTION, statusMarkSize())
            Spacer(Modifier.height(Dim.gapTight))
            Prose(
                if (h.cautionToday == 1) "확인이 필요한 문자가 왔어요" else "확인이 필요한 문자가 ${h.cautionToday}통 왔어요",
                style = Type.Hero36.copy(color = Ink),
            )
            Spacer(Modifier.height(Dim.gapTight))
            // 불확실하니 권유형이다(APP_WRITING ⑥). 링크 🟡 은 "열기 전에", 링크 없는 🟡 은 "답하기 전에"(서버2 요약)를 한 문장에.
            Prose("그 문자의 링크를 열거나 답하기 전에 한 번 더 확인해 주세요.", style = Type.Body18.copy(color = Ink))
        }
        HomeStatus.NEUTRAL -> {
            Prose("보호 중", style = Type.Hero36.copy(color = Ink))
            Spacer(Modifier.height(Dim.gapTight))
            // "자동으로"는 잡초다 — 다음 줄의 "따로 하실 일은 없어요"가 이미 하는 말이다(APP_WRITING ②).
            val rest = if (hasTask) "" else "\n따로 하실 일은 없어요."
            Prose("오는 문자를 대신 확인하고 있어요.$rest", style = Type.Body18.copy(color = Ink))
        }
    }
}

/** 보호가 켜져 있고 보호자와 연결돼 있을 때. */
@Composable
private fun ConnectedHeader(guardianName: String, h: Headline) {
    Column {
        StatusHeadline(h, hasTask = false)
        Spacer(Modifier.height(Dim.gapTight))
        GuardianLine(guardianName)
    }
}

/**
 * 미연결 상태. "아직 연결되지 않았습니다" 같은 부정형 통보를 큰 글자로 띄우지 않는다.
 * 앞으로 무슨 일이 있을지 한 줄로 말하고(APP_WRITING ⑧), 연결 흐름이 실제로 있을 때만 버튼을 둔다.
 */
@Composable
private fun UnconnectedHeader(h: Headline, onConnect: (() -> Unit)?) {
    Column {
        StatusHeadline(h, hasTask = onConnect != null)
        Spacer(Modifier.height(Dim.gapTight))
        Prose(
            "보호자를 연결하면 위험할 때 보호자에게도 알려드려요.",
            style = Type.Body18.copy(color = InkSecondary),
        )
        if (onConnect != null) {
            Spacer(Modifier.height(Dim.gapSection))
            PrimaryAction("보호자 연결하기", onConnect)
        }
    }
}

/**
 * "오늘" 카드 — 두 숫자를 나란히(토스·은행 앱의 요약 칸). 글자가 커서 두 칸이 안 들어가면([compact]) 위아래로 쌓는다.
 *
 * 위험 건수 ≥ 1 이면 숫자 왼쪽에 팔각형 배지를 붙인다. #8E0000 과 #1A1A1A 의 상호 대비는
 * 1.78:1 이라 2형 색각·저시력에서 둘은 같은 검정이고, 색만 바꾸면 이 화면의 길찾기가
 * 정확히 DESIGN.md 3절이 보호하려던 사용자에게만 작동하지 않는다.
 */
@Composable
private fun TodayStats(scanned: Int, danger: Int) {
    if (compact) {
        Column {
            Stat("검사한 문자", scanned, isDanger = false)
            Spacer(Modifier.height(Dim.gapTight))
            Stat("위험 발견", danger, isDanger = danger > 0)
        }
    } else {
        Row {
            Stat("검사한 문자", scanned, isDanger = false, Modifier.weight(1f))
            Spacer(Modifier.width(Dim.gapTight))
            Stat("위험 발견", danger, isDanger = danger > 0, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Stat(label: String, value: Int, isDanger: Boolean, modifier: Modifier = Modifier) {
    val number = buildAnnotatedString {
        append(value.toString())
        withStyle(SpanStyle(fontSize = Type.metricUnitSize)) { append("건") }
    }
    Column(modifier) {
        Prose(label, style = Type.Body18.copy(color = InkSecondary))
        Spacer(Modifier.height(Dim.badgeGap))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isDanger) {
                SignalMark(Signal.DANGER, markSize(badgeMarkSp))
                Spacer(Modifier.width(Dim.badgeGap))
            }
            BasicText(number, style = Type.Metric32.copy(color = if (isDanger) SignalDanger else Ink))
        }
    }
}
