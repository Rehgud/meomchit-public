package com.meomchit.ui.component

import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Paper
import com.meomchit.ui.theme.RuleStructural
import com.meomchit.ui.theme.Scrim
import com.meomchit.ui.theme.Type

/**
 * S4 — 상세 (Bottom Sheet). material3 의 ModalBottomSheet 를 쓰지 않고 직접 만든다.
 *
 * 그림자가 없다. 그림자는 노안에서 경계를 흐린다. Scrim 과 **둥근 윗모서리**(카드와 같은 20dp)로 분리한다
 * (2026-10-25 개편 — 처음엔 반경 0 + 상단 2dp 조판선이었는데, 카드가 둥글어진 화면에서 각진 시트만 표처럼 읽혔다).
 *
 * **URL 은 앱 전체에서 여기에만 나온다.** APP_UX_SPEC 4절: 고령 사용자에게
 * `kbstarr-security.tk` 는 판단 근거가 안 되고 오히려 "kbstar 가 보이니 진짜"로 읽힌다.
 * 그래서 경고·차단 화면에는 URL 을 두지 않고, 확인하고 싶은 사람만 여기서 본다.
 *
 * ## 출구가 셋이고 셋 다 살아 있다 (2026-09-08 검수)
 *
 * 1. **[닫기]는 스크롤 밖에 고정한다.** 글꼴 200% 에서 시트가 85% 상한까지 차면 스크롤 안의
 *    [닫기]는 화면 밖으로 나갔다(fs2 스크린샷 실측). S3·S5 가 같은 이유로 액션을 스크롤 밖에
 *    둔 규칙을 시트만 안 지키고 있었다. 내용은 `weight(1f, fill = false)` 라 짧으면 시트도 짧다.
 * 2. **뒤로가기는 시트만 닫는다.** BackHandler 가 없으면 홈에서는 앱이, S3 에서는 경고 화면이
 *    통째로 사라진다 — 고령 사용자에게 가장 학습된 탈출 동작이 경고를 지웠다.
 * 3. **스크림 탭.** TalkBack 이 "닫기, 버튼"으로 읽도록 role·label 을 준다.
 *
 * 진입·퇴장은 150ms 페이드 — DESIGN 4절 "화면 전환은 페이드만". 시트가 갑자기 나타나면
 * 무엇이 어디서 왔는지 알 수 없다. 시스템 애니메이션 배율이 0 이면 즉시 뜬다.
 *
 * 화면 높이의 85% 를 넘지 않는다. 꽉 차면 Scrim 이 사라져 시트가 아니라 새 화면으로
 * 읽히고, 그러면 바깥을 눌러 닫는다는 것을 알 수 없다.
 *
 * @param analysisId 서버가 발급한 상관 키. 화면에는 **"확인 번호"** 로 쓴다 —
 *   보호자에게 물어보거나 문의할 때 대조할 값이지 사용자가 해석할 것이 아니다.
 */
@Composable
fun DetailSheet(
    title: String,
    signal: Signal,
    meta: String,
    url: String?,
    reasons: List<String>,
    onDismiss: () -> Unit,
    redirectChain: List<String> = emptyList(),
    finalUrl: String? = null,
    analysisId: String? = null,
    /** 첫 주소의 이름. QR 코드에서 읽은 링크는 "QR 코드에 있던 주소"다([com.meomchit.ui.screen.ScanRecords.addressLabelOf]). */
    addressLabel: String = "문자에 있던 주소",
) {
    val context = LocalContext.current
    val fadeMs = remember { fadeDurationMs(context) }
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    val dismiss = { visible.targetState = false }

    // 퇴장 페이드가 끝난 뒤에 진짜로 닫는다. 그 전에 onDismiss 를 부르면 시트가 뚝 사라진다.
    LaunchedEffect(visible.currentState, visible.isIdle) {
        if (visible.isIdle && !visible.currentState) onDismiss()
    }
    BackHandler { dismiss() }

    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * Dim.sheetMaxRatio).dp
    val scroll = rememberScrollState()

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visibleState = visible,
            enter = fadeIn(tween(fadeMs)),
            exit = fadeOut(tween(fadeMs)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "닫기",
                    ) { dismiss() }
            )
        }
        AnimatedVisibility(
            visibleState = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(fadeMs)),
            exit = fadeOut(tween(fadeMs)),
        ) {
            Column(
                Modifier
                    // 넓은 화면에서는 본문 열 + 시트 여백 폭으로 가운데 선다. 폰에서는 gutterExtra = 0 이라 화면 폭 그대로.
                    // 폭을 screenWidthDp 로 계산하지 않는다 — 정수로 잘린 값이라 시트가 1px 모자라 왼쪽 끝에 스크림 선이 남았다.
                    .padding(horizontal = Dim.gutterExtra)
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .clip(RoundedCornerShape(topStart = Dim.radiusCard, topEnd = Dim.radiusCard))
                    .background(Paper)
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(scroll)
                        .padding(Dim.padSheet),
                ) {
                    SignalBadge(signal)
                    Spacer(Modifier.height(Dim.gapTight))
                    Prose(title, style = Type.Title28.copy(color = Ink))
                    Spacer(Modifier.height(Dim.badgeGap))
                    Prose(meta, style = Type.Caption16.copy(color = InkSecondary))

                    if (reasons.isNotEmpty()) {
                        Spacer(Modifier.height(Dim.gapBlock))
                        Prose("이렇게 판단했어요", style = Type.Label20.copy(color = Ink))
                        // 서버가 보낸 문장을 그대로 출력한다. 앱에서 다시 쓰지 않는다
                        // (METADATA_SCOPE 3절 — 임의로 바꾸면 톤이 깨진다).
                        // S3 는 3줄까지만 보여줬다. 여기서는 **전부** 펼친다.
                        reasons.forEach {
                            Spacer(Modifier.height(Dim.gapTight))
                            ReasonLine(it, color = Ink)
                        }
                    }

                    // 주소 블록. **체인이 있으면 체인 하나가 이야기를 다 한다.**
                    //
                    // 처음엔 "거쳐 간 주소들" + "문자에 있던 주소" + "실제로 도착하는 곳"을
                    // 따로 그렸는데, 화면에서 보니 같은 주소가 세 번 나왔다 — 체인의 첫 항목이
                    // 곧 문자에 있던 주소고, 마지막 항목이 곧 도착지다. 번호(1. 2.)도 뺐다.
                    // 긴 주소 옆의 번호는 줄바꿈만 만들고, **순서는 위아래로 이미 보인다.**
                    // 남는 건 각 줄이 무엇인지 말해주는 이름뿐이다.
                    Spacer(Modifier.height(Dim.gapBlock))
                    if (redirectChain.size >= 2) {
                        redirectChain.forEachIndexed { i, hop ->
                            if (i > 0) Spacer(Modifier.height(Dim.gapTight))
                            LabelValue(
                                label = when (i) {
                                    0 -> addressLabel
                                    redirectChain.lastIndex -> "실제로 도착한 곳"
                                    else -> "거쳐 간 주소"
                                },
                                value = hop,
                                // 도착지가 이 블록의 결론이다. 중간 홉은 한 단계 물린다.
                                valueColor = if (i == redirectChain.lastIndex) Ink else InkSecondary,
                            )
                        }
                    } else {
                        if (url != null) LabelValue(addressLabel, url)
                        // 체인이 없어도 최종 주소가 다르면 그건 말해줘야 한다.
                        if (finalUrl != null && finalUrl != url) {
                            Spacer(Modifier.height(Dim.gapTight))
                            LabelValue("실제로 도착한 곳", finalUrl)
                        }
                    }

                    if (analysisId != null) {
                        Spacer(Modifier.height(Dim.gapBlock))
                        Box(Modifier.fillMaxWidth().height(Dim.ruleThin).background(RuleStructural))
                        Spacer(Modifier.height(Dim.gapTight))
                        Prose(
                            "확인 번호 $analysisId",
                            style = Type.Caption16.copy(color = InkSecondary),
                        )
                    }
                    Spacer(Modifier.height(Dim.gapTight))
                }

                // ── 스크롤 밖 고정 액션 (S3·S5 와 같은 규칙) ──
                // 스크롤은 선에서 잘리고 표지는 선 아래. slack = 끝 Spacer + 스크롤 안 아래 padding.
                Box(Modifier.fillMaxWidth().height(Dim.ruleThin).background(RuleStructural))
                MoreBelowHint(scroll, color = InkSecondary, slack = Dim.gapTight + Dim.padSheet, inset = Dim.padSheet)
                Spacer(Modifier.height(Dim.gapTight))
                PrimaryAction("닫기", dismiss, Modifier.padding(horizontal = Dim.padSheet))
                Spacer(Modifier.height(Dim.gapTight))
            }
        }
    }
}

/**
 * 시스템 "애니메이션 배율"을 존중한다(DESIGN 4절). 0 이면 페이드 없이 즉시 뜬다.
 * Compose 의 tween 은 이 설정을 자동으로 따르지 않으므로 직접 읽는다.
 */
private fun fadeDurationMs(context: Context): Int {
    val scale = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    return if (scale <= 0f) 0 else (SHEET_FADE_MS * scale).toInt()
}

private const val SHEET_FADE_MS = 150
