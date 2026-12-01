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
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.meomchit.ui.component.HeroHeading
import com.meomchit.ui.component.MoreBelowHint
import com.meomchit.ui.component.PrimaryAction
import com.meomchit.ui.component.Prose
import com.meomchit.ui.component.ReasonLine
import com.meomchit.ui.component.Signal
import com.meomchit.ui.component.SignalPanel
import com.meomchit.ui.component.TextAction
import com.meomchit.ui.component.signalSurface
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.compactHeight

/** G2 의 결정 상태. 다이얼로그·토스트 없음 — S3 확인 상태와 같은 방식으로 하단·헤드라인이 바뀐다. */
enum class BlockState { Deciding, Blocking, Blocked, Failed }

/**
 * G2 — 보호자 알림 상세 + [차단하기]. **머니샷의 시작점.** S3 와 같은 전면 신호면, 주어만 다르다.
 *
 * "한 화면 한 결정"(DESIGN 4절)과의 화해 — 결정은 하나다: *차단할 것인가.* [차단하기]가 기본 버튼인 이유:
 * 안전한 쪽이 크다. 오탐을 차단하면 자녀 휴대폰에서 링크 하나가 안 열린다. 위험을 "괜찮아요" 하면
 * 자녀가 노출된 채다. 비용이 비대칭이다. "괜찮아요"는 🔴을 뒤집는 예외 행동이라 S3 의 "그래도 열기"
 * 자리(한 칸 아래, 흐리지 않는다)에 있고, 2차 확인은 없다 — 자녀 휴대폰에 아무 영향이 없다.
 *
 * [닫기]를 두지 않는다. 아무것도 안 하는 것은 뒤로가기다(이벤트는 G1 에 "확인 필요"로 남는다).
 *
 * 차단 뒤에는 하단이 아니라 **헤드라인이 바뀐다** — "차단했어요 / 이제 ○○ 님 휴대폰에서 이 링크가 열리지 않아요."
 * 실패는 버튼 위 한 줄, 관문 거부 문구와 같은 형("차단하지 못했어요. 다시 한 번 눌러 주세요.").
 * 성공 판정은 200 이 아니라 정책 반영이다(GuardianAlertRepository).
 *
 * [linkless] — 링크 없는 위험 문자(MESSAGE_SMISHING). 막을 링크가 없으니 [차단하기]를 그리지 않는다(그리면 늘
 * "차단하지 못했어요"다). 보호자가 할 일은 자녀에게 전하는 것이라 리드가 그걸 말하고, 기본 버튼은 [확인했어요]다 —
 * 이 알림을 "확인 필요"에서 내리는 길이 그것뿐이다(뒤로가기는 그대로 둔다). [괜찮아요]는 같은 일을 하므로 그리지 않는다.
 */
@Composable
fun GuardianAlertScreen(
    childName: String,
    signal: Signal,
    messageMeta: String,
    reasons: List<String>,
    state: BlockState,
    onBlock: () -> Unit,
    onDetail: () -> Unit,
    onOk: () -> Unit,
    onClose: () -> Unit,
    linkless: Boolean = false,
    /** 자녀가 QR 코드를 찍었다(이벤트 source). 문자가 온 것이 아니라 자녀가 한 일이라 주어가 바뀐다. */
    fromQr: Boolean = false,
) {
    val surface = signalSurface(signal)
    val scroll = rememberScrollState()
    val linksInScroll = compactHeight
    val danger = signal == Signal.DANGER

    val title = when {
        state == BlockState.Blocked -> "차단했어요"
        // "QR 코드"는 한 낱말처럼 읽힌다 — 사이를 NBSP 로 붙여 "위험한 QR / 코드를"처럼 꺾이지 않게 한다.
        fromQr && danger -> "$childName 님이 위험한 QR 코드를 찍었어요"
        fromQr -> "$childName 님이 확인이 필요한 QR 코드를 찍었어요"
        danger -> "$childName 님 휴대폰에 위험한 문자가 왔어요"
        else -> "$childName 님 휴대폰에 확인이 필요한 문자가 왔어요"
    }
    val lead = when {
        state == BlockState.Blocked -> "이제 $childName 님 휴대폰에서 이 링크가 열리지 않아요."
        linkless && danger -> "링크가 없는 문자라 막을 것이 없어요. $childName 님에게 이 문자가 시키는 대로 하지 말라고 전해 주세요."
        linkless -> "링크가 없는 문자라 막을 것이 없어요. $childName 님에게 답하기 전에 한 번 더 확인하라고 전해 주세요."
        fromQr -> "차단하면 그 휴대폰에서 이 QR 코드의 링크가 열리지 않아요."
        else -> "차단하면 그 휴대폰에서 문자 속 링크가 열리지 않아요."
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(surface.background)
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            // 도형은 TalkBack 에서 침묵한다 — 제목이 판정어를 읽는다(🟡 문장에는 "주의"가 없다). HeroHeading 참조.
            HeroHeading(signal, title, color = surface.onSurface, inverted = surface.invertMark, wordmarkColor = surface.onSurfaceSecondary)
            Spacer(Modifier.height(Dim.gapTight))
            Prose(lead, Modifier.padding(horizontal = Dim.gutter), style = Type.Lead22.copy(color = surface.onSurfaceSecondary))
            Spacer(Modifier.height(Dim.gapTight))
            Prose(messageMeta, Modifier.padding(horizontal = Dim.gutter), style = Type.Caption16.copy(color = surface.onSurfaceSecondary))

            if (reasons.isNotEmpty()) {
                Spacer(Modifier.height(Dim.gapSection))
                SignalPanel(surface.panel) {
                    Prose("이렇게 판단했어요", style = Type.Label20.copy(color = surface.onSurface))
                    // 서버 문장 그대로, 3줄까지. 없으면 블록을 통째로 안 그린다 — 앱이 근거를 지어내지 않는다.
                    reasons.take(3).forEach {
                        Spacer(Modifier.height(Dim.gapTight))
                        ReasonLine(it, color = surface.onSurface)
                    }
                }
            }

            if (linksInScroll && state != BlockState.Blocked && state != BlockState.Blocking) {
                Spacer(Modifier.height(Dim.gapSection))
                SecondaryLinks(surface.actions, onDetail, onOk, showOk = !linkless, fromQr = fromQr)
            }
            Spacer(Modifier.height(Dim.gapScreen))
        }

        // ── 스크롤 밖 고정 액션 ──
        // 스크롤은 이 선에서 잘리고 "더 있어요"는 선 아래(고정 영역)에 선다 — 본문 다음 줄처럼 읽히지 않게(2026-09-27 검토).
        Box(Modifier.fillMaxWidth().height(Dim.ruleThin).background(surface.rule))
        MoreBelowHint(scroll, color = surface.onSurfaceSecondary)
        Spacer(Modifier.height(Dim.gapTight))
        when (state) {
            BlockState.Blocking -> {
                // 비활성 버튼을 만들지 않는다 — 버튼을 감추고 문장이 대신한다.
                Prose("차단하고 있어요.", Modifier.padding(horizontal = Dim.gutter), style = Type.Label20.copy(color = surface.onSurface))
            }
            BlockState.Blocked -> {
                PrimaryAction("닫기", onClose, Modifier.padding(horizontal = Dim.gutter), surface = surface.actions)
            }
            BlockState.Deciding, BlockState.Failed -> {
                if (state == BlockState.Failed) {
                    Prose(
                        "차단하지 못했어요. 다시 한 번 눌러 주세요.",
                        Modifier.padding(horizontal = Dim.gutter),
                        style = Type.Body18.copy(color = surface.onSurface),
                    )
                    Spacer(Modifier.height(Dim.gapTight))
                }
                if (linkless) PrimaryAction("확인했어요", onOk, Modifier.padding(horizontal = Dim.gutter), surface = surface.actions)
                else PrimaryAction("차단하기", onBlock, Modifier.padding(horizontal = Dim.gutter), surface = surface.actions)
                if (!linksInScroll) {
                    Spacer(Modifier.height(Dim.gapTight))
                    SecondaryLinks(surface.actions, onDetail, onOk, showOk = !linkless, fromQr = fromQr)
                }
            }
        }
        Spacer(Modifier.height(Dim.screenBottom))
    }
}

@Composable
private fun SecondaryLinks(
    actions: com.meomchit.ui.component.ActionSurface,
    onDetail: () -> Unit,
    onOk: () -> Unit,
    showOk: Boolean = true,
    fromQr: Boolean = false,
) {
    TextAction("자세히 보기", onDetail, surface = actions)
    if (!showOk) return
    // 예외 행동은 한 칸 더 벌린다 — 흐리게 하지 않는다(S3 "그래도 열기"와 같은 규칙).
    Spacer(Modifier.height(Dim.gapBlock))
    TextAction("괜찮아요", onOk, surface = actions, onClickLabel = if (fromQr) "괜찮은 QR 코드로 표시하기" else "괜찮은 문자로 표시하기")
}
