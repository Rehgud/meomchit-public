package com.meomchit.ui.screen

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import com.meomchit.ui.component.HeroHeading
import com.meomchit.ui.component.MoreBelowHint
import com.meomchit.ui.component.PrimaryAction
import com.meomchit.ui.component.Prose
import com.meomchit.ui.component.ReasonLine
import com.meomchit.ui.component.Signal
import com.meomchit.ui.component.SignalSurface
import com.meomchit.ui.component.signalSurface
import com.meomchit.ui.component.TextAction
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.compactHeight
import kotlinx.coroutines.delay
import com.meomchit.ui.component.SignalPanel

/**
 * S3 — 경고 화면. **시연의 얼굴이다.**
 *
 * `/v1/analyze` 응답이 그대로 이 화면의 데이터 모델이다. 앱에서 새로 만드는 문장이 없다 —
 * `title` · `summaryMessage` · `detailReasons` 를 서버가 준 그대로 출력한다
 * (METADATA_SCOPE 3절 · DESIGN.md 5절 — 앱이 다시 쓰면 톤이 깨진다).
 *
 * ## 신호마다 화면을 통째로 물들인다 — 신호등이니까
 *
 * - 🔴 위험: `#8E0000` 전면 + **흰 글자**(9.77:1 AAA) + 흰 팔각형
 * - 🟡 주의: `#F0A500` 전면 + **먹 글자**(8.36:1 AAA) + 먹 삼각형
 *
 * 경보 강도의 단계는 **면적이 아니라 색상과 극성**이 만든다. 어두운 적색 위 흰 글자는
 * 불길하고, 밝은 앰버 위 검은 글자는 주의를 끈다 — 도로 표지가 쓰는 그 차이 그대로다.
 *
 * ## "그래도 열기"를 없애지 않는다. 대신 🔴은 두 번 묻는다
 *
 * APP_UX_SPEC 4절: *"오탐 시 사용자가 갇히면 앱을 지운다."* 우리가 기본 브라우저라
 * 여기서 막다른 길을 만들면 사용자는 폰에서 웹을 못 여는 것으로 받아들인다.
 *
 * 🔴에서는 한 번 더 확인한다. 다이얼로그를 띄우지 않고 **하단 액션 영역을 확인 상태로
 * 바꾼다** — 다이얼로그가 뜨면 고령 사용자가 "무엇을 눌러야 원래대로 돌아가는지"를
 * 한 번 더 판단해야 하기 때문이다. 확인 상태에서도 **기본 버튼은 여전히 [닫기]** 다.
 *
 * **확인 링크는 방금 누른 좌표에 오지 않는다** (2026-09-08 검수, 2026-09-27 코드리뷰). 확인 단계는 늘
 * **고정 영역**에 열고, 순서는 손가락이 있던 곳이 정한다 — 링크가 고정 영역 맨 아래였으면 [질문 / 예 / 닫기]
 * (손가락 아래엔 [닫기]), 링크가 스크롤 안이었으면 [질문 / 닫기 / 예]("예"는 맨 아래, 손가락 아래엔 질문이나 [닫기]).
 * 겹침은 글자 상자가 아니라 터치 영역(60dp)으로 잰다. 보조로 확인 상태 진입 후 0.5초는 '예'를 무시한다
 * (잔여 탭 가드. 시각적 흐림이 아니라 시간 가드라 "고장" 오독이 없다).
 *
 * **세로가 빠듯하면([compactHeight]) 보조 링크를 스크롤 안으로 내린다** — 글꼴 ≥ 1.4 이거나 화면이 낮을 때
 * (Z Fold8 커버·펼침, 갤럭시 S 기본 크기). 고정 영역이 높이의 35% 를 넘으면 제목·요약 다음이 바로 버튼이고
 * 근거는 0줄 보였다. 고정 규칙의 근거는 [닫기] 하나다. "자세히 보기"·"그래도 열기"는 근거 뒤로 간다.
 *
 * **보호자가 차단한 링크에는 "그래도 열기"가 없다**(`canOverride = false`).
 *
 * **🟢 은 QR 코드를 확인했을 때만 이 화면에 온다**(문자의 🟢 은 아무것도 띄우지 않는다). 사용자가 열려고 비춘 것이라
 * 기본 버튼이 [링크 열기]이고, [닫기]는 "그래도 열기" 자리로 내려간다.
 *
 * ## 어느 문자 이야기인지 말해준다 — 단, 문자 내용은 인용하지 않는다
 *
 * 스미싱 본문은 *"국민지원금 신청 안내"* 처럼 그 자체가 설득 장치다. 경고 화면에서
 * 그걸 큰 글씨로 다시 보여주면 우리가 깨려던 설득을 우리가 되살린다. 여기서 필요한 것은
 * **식별**이지 내용이 아니다 — 시각과 발신번호 한 줄.
 *
 * @param reasons 서버가 준 근거. **여기서 3줄까지만 보여주고** 나머지는 S4 로 보낸다.
 * @param messageMeta `"오후 11:05 · 010-1234-5678에서 온 문자"`. 없으면 줄이 사라진다.
 */
@Composable
fun WarnScreen(
    signal: Signal,
    title: String,
    summary: String,
    reasons: List<String>,
    canOverride: Boolean,
    onClose: () -> Unit,
    onDetail: () -> Unit,
    onOpenAnyway: () -> Unit,
    messageMeta: String? = null,
) {
    val surface = signalSurface(signal)
    var confirming by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(confirming) {
        armed = false
        if (confirming) {
            delay(CONFIRM_ARM_MS)
            armed = true
        }
    }

    // 확인 단계에서 뒤로가기는 앱을 닫는 게 아니라 한 걸음 되돌린다.
    BackHandler(enabled = confirming) { confirming = false }

    val scroll = rememberScrollState()
    val linksInScroll = compactHeight
    val onOverride = { if (signal == Signal.DANGER) confirming = true else onOpenAnyway() }
    val opensFirst = signal == Signal.SAFE && canOverride
    val closeLink = if (opensFirst) onClose else null

    Column(
        Modifier
            .fillMaxSize()
            .background(surface.background)
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        // 스크롤 영역 — fontScale 2.0 에서도 [닫기]가 항상 화면 안에 남도록
        // 기본 버튼은 스크롤 밖에 둔다 (BlockScreen 과 같은 규칙).
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(scroll),
        ) {
            // 서버 문장 — 앱에서 다시 쓰지 않는다. 머리 여백·워드마크·도형·판정어 semantics·가로 배치는 HeroHeading 이 맡는다.
            HeroHeading(signal, title, color = surface.onSurface, inverted = surface.invertMark, wordmarkColor = surface.onSurfaceSecondary)
            Spacer(Modifier.height(Dim.gapTight))
            Prose(
                summary,
                Modifier.padding(horizontal = Dim.gutter),
                style = Type.Lead22.copy(color = surface.onSurfaceSecondary),
            )
            if (messageMeta != null) {
                Spacer(Modifier.height(Dim.gapTight))
                Prose(
                    messageMeta,
                    Modifier.padding(horizontal = Dim.gutter),
                    style = Type.Caption16.copy(color = surface.onSurfaceSecondary),
                )
            }

            if (reasons.isNotEmpty()) {
                // 근거는 한 묶음이다 — 처음엔 2dp 조판선 아래 이어 썼는데, 카드로 나눈 홈과 같은 모양으로 묶었다(2026-10-25).
                Spacer(Modifier.height(Dim.gapSection))
                SignalPanel(surface.panel) {
                    Prose("이렇게 판단했어요", style = Type.Label20.copy(color = surface.onSurface))
                    reasons.take(MAX_REASONS).forEach {
                        Spacer(Modifier.height(Dim.gapTight))
                        ReasonLine(it, color = surface.onSurface)
                    }
                }
            }

            if (linksInScroll) {
                Spacer(Modifier.height(Dim.gapSection))
                // 확인 단계에서는 여기 "그래도 열기"를 거둔다 — 답은 고정 영역에 있고, 남겨 두면 눌러도 아무 일 없는 링크가
                // 스크롤 아래에 남아 "더 있어요" 표지까지 켰다(2026-09-28 화면 검토).
                SecondaryLinks(surface, canOverride && !confirming, onDetail, onOverride, closeLink)
            }
            Spacer(Modifier.height(Dim.gapScreen))
        }

        // ── 스크롤 밖 고정 액션 ──
        // 스크롤은 이 선에서 잘리고 "더 있어요"는 선 아래(고정 영역)에 선다 — 본문 다음 줄처럼 읽히지 않게(2026-09-27 검토).
        Box(Modifier.fillMaxWidth().height(Dim.ruleThin).background(surface.rule))
        MoreBelowHint(scroll, color = surface.onSurfaceSecondary)
        Spacer(Modifier.height(Dim.gapTight))

        // 🔴 확인 단계는 링크가 어디 있었든 **고정 영역에** 연다 — 스크롤 안에 열면 "예"가 늘 화면 밖이었다(질문 한 줄 +
        // "예"가 방금 누른 자리 아래로 자라는데 스크롤은 그대로라서, 2026-09-27 코드리뷰). "예"의 자리는 손가락이 있던 곳이 정한다:
        //  - 링크가 고정 영역 맨 아래에 있었으면 손가락도 맨 아래다 → [질문 / 예 / 닫기], 손가락 아래엔 [닫기].
        //  - 링크가 스크롤 안(고정 영역 위)에 있었으면 → [질문 / 닫기 / 예], "예"는 맨 아래라 손가락 아래엔 질문이나 [닫기].
        if (confirming) {
            ConfirmQuestion(surface)
            Spacer(Modifier.height(Dim.gapTight))
            if (!linksInScroll) {
                ConfirmYes(surface, armed, onOpenAnyway)
                Spacer(Modifier.height(Dim.gapTight))
            }
        }
        PrimaryAction(
            label = if (opensFirst) "링크 열기" else "닫기",
            onClick = if (opensFirst) onOpenAnyway else onClose,
            modifier = Modifier.padding(horizontal = Dim.gutter),
            surface = surface.actions,
        )
        if (confirming && linksInScroll) {
            Spacer(Modifier.height(Dim.gapTight))
            ConfirmYes(surface, armed, onOpenAnyway)
        }
        if (!linksInScroll && !confirming) {
            Spacer(Modifier.height(Dim.gapTight))
            SecondaryLinks(surface, canOverride, onDetail, onOverride, closeLink)
        }
        Spacer(Modifier.height(Dim.screenBottom))
    }
}

/**
 * "자세히 보기"(확인)와 "그래도 열기"(위험)를 같은 간격으로 붙여 두면 한 묶음으로 읽힌다.
 * 한 칸 더 벌려 예외적 행동이라는 것을 보이게 한다.
 *
 * 색을 흐리게 해서 약하게 만들지는 **않는다.** 고령 사용자는 흐린 것을 "고장"으로 읽고
 * (DESIGN.md 1절), 오탐일 때 탈출구를 못 찾으면 앱을 지운다. 약하게 만드는 수단은 간격과 순서뿐이다.
 */
@Composable
private fun SecondaryLinks(
    surface: SignalSurface,
    canOverride: Boolean,
    onDetail: () -> Unit,
    onOverride: () -> Unit,
    /** 🟢 에서는 여는 것이 기본 버튼이라 [닫기]가 "그래도 열기" 자리에 온다. */
    onClose: (() -> Unit)?,
) {
    TextAction("자세히 보기", onDetail, surface = surface.actions)
    if (onClose != null) {
        Spacer(Modifier.height(Dim.gapTight))
        TextAction("닫기", onClose, surface = surface.actions)
    } else if (canOverride) {
        Spacer(Modifier.height(Dim.gapBlock))
        // 🟡은 바로 열린다. 🔴만 한 번 더 묻는다 (APP_UX_SPEC 4절).
        TextAction("그래도 열기", onOverride, surface = surface.actions, onClickLabel = "링크 열기")
    }
}

/** 🔴 두 번째 확인의 질문. 답("예")과 [닫기]의 순서는 호출부가 손가락 위치로 정한다. */
@Composable
private fun ConfirmQuestion(surface: SignalSurface) {
    Prose(
        "정말 이 링크를 여시겠어요?",
        // 나타나는 순간 TalkBack 이 읽는다 — 안 그러면 "그래도 열기"를 두 번 탭해도 아무 일이 없는 것처럼 들린다.
        Modifier.padding(horizontal = Dim.gutter).semantics { liveRegion = LiveRegionMode.Polite },
        style = Type.Label20.copy(color = surface.onSurface),
    )
}

/** 🔴 두 번째 확인의 답. 확인 상태 진입 후 0.5초는 눌러도 무시한다([armed]). */
@Composable
private fun ConfirmYes(surface: SignalSurface, armed: Boolean, onOpenAnyway: () -> Unit) {
    TextAction(
        "예, 그래도 열게요",
        onClick = { if (armed) onOpenAnyway() },
        surface = surface.actions,
        onClickLabel = "링크 열기",
    )
}

/** 근거 표시 상한. 넘으면 자르지 않고 상위 3개만 보이고 나머지는 S4 로 간다. */
private const val MAX_REASONS = 3

/** 확인 상태 진입 후 '예'를 무시하는 시간. 잔여 탭·긴 누름이 링크 열기로 이어지지 않게. */
private const val CONFIRM_ARM_MS = 500L
