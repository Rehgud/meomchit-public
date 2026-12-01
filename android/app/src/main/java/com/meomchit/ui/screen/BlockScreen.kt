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
import com.meomchit.ui.component.ActionSurface
import com.meomchit.ui.component.LabelValue
import com.meomchit.ui.component.MoreBelowHint
import com.meomchit.ui.component.PrimaryAction
import com.meomchit.ui.component.Prose
import com.meomchit.ui.component.Signal
import com.meomchit.ui.component.TextAction
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.OnDanger
import com.meomchit.ui.theme.OnDangerRule
import com.meomchit.ui.theme.OnDangerSecondary
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.compactHeight
import com.meomchit.ui.component.SignalPanel
import com.meomchit.ui.theme.DangerSurface
import com.meomchit.ui.theme.OnDangerPanel

/**
 * S5 — 차단 화면. ①.5 스파이크의 산출 화면이자 **머니샷의 종점**이다.
 *
 * 설계 결정 4가지:
 *
 * 1. **스파이크 증거는 워드마크다, URL 이 아니다.** 상단 "멈칫" 한 줄이 스크린샷 한 장으로
 *    "우리 앱이 이 링크를 받았다"를 증명한다. APP_UX_SPEC 4절이 URL 노출을 금지한 이유
 *    (`kbstarr-security.tk` 가 고령 사용자에게 "kbstar 가 보이니 진짜"로 읽힌다)를
 *    깨지 않고 같은 목적을 달성한다. 주소는 [자세히 보기] 시트에만 있다.
 *
 * 2. **팔각형을 반전시킨다.** 배경이 #8E0000 이므로 도형을 흰색으로 채우고 막대를
 *    #8E0000 으로 그린다(9.77:1). 단색 모드에서 바탕 반전 + 형태 + 판정어 3중이라
 *    색을 완전히 빼도 위험이 읽힌다.
 *
 * 3. **도형이 왼쪽 거터에 있다.** 전면 경고에서 도형을 정중앙에 두는 것이 가장 흔한
 *    템플릿 배치인데, 여기서는 척추 위에 세운다. 시선이 워드마크 → 도형 → 제목 →
 *    문장 → 근거로 같은 세로선을 타고 내려온다.
 *
 * 4. **"그래도 열기"가 없고, 죽은 버튼도 없다.** 보호자 차단은 사용자가 뒤집을 수 있는
 *    결정이 아니다. 대신 "물어봐 주세요" 문장으로 출구를 남긴다. "자세히 보기"는
 *    2026-09-08 검수 전까지 빈 람다였다 — 시연 종점에서 심사위원이 누르면 무반응.
 *    지금은 인텐트에 실려 온 주소·보호자·시각으로 S4 시트를 연다. 열 수 없으면(null) 링크를 감춘다.
 *
 * 문장은 세 줄이 각자 다른 말을 한다(2026-09-08): 제목=판정, 리드=누가 그렇게 했나,
 * 출구=꼭 열어야 하면 어떻게. "차단한 사람: 김보호 님" 행은 리드의 반복이라 뺐다 —
 * 같은 화면에 이름이 세 번 나왔고, fs2.0 에서 그 반복 때문에 시각이 [닫기] 아래로 밀렸다.
 *
 * @param blockedAtText "9월 2일 오후 3시 12분". 모르면 null — 행 자체를 그리지 않는다.
 *   라벨 아래 하이픈 하나("-")는 소리 내어 읽을 수 없다.
 */
@Composable
fun BlockScreen(
    guardianName: String,
    blockedAtText: String?,
    onClose: () -> Unit,
    onDetail: (() -> Unit)?,
) {
    val scroll = rememberScrollState()
    val linksInScroll = compactHeight

    Column(
        Modifier
            .fillMaxSize()
            .background(DangerSurface)
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        // 스크롤 영역 — fontScale 2.0 에서도 [닫기]가 항상 화면 안에 남도록
        // 기본 버튼은 스크롤 밖에 둔다.
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(scroll),
        ) {
            // 줄바꿈은 Hero36 의 어절 단위 Balanced 줄바꿈에 맡긴다("\n" 하드코딩은 fs2.0 에서 이중 줄바꿈이 된다).
            HeroHeading(Signal.DANGER, "보호자가 차단한 링크예요", color = OnDanger, inverted = true, wordmarkColor = OnDangerSecondary)
            Spacer(Modifier.height(Dim.gapTight))
            Prose(
                "$guardianName 님이 이 링크를 열지 않도록 설정해 두셨어요.",
                Modifier.padding(horizontal = Dim.gutter),
                style = Type.Lead22.copy(color = OnDangerSecondary),
            )

            Spacer(Modifier.height(Dim.gapSection))
            SignalPanel(OnDangerPanel) {
                if (blockedAtText != null) {
                    LabelValue(
                        "차단한 시각",
                        blockedAtText,
                        labelColor = OnDangerSecondary,
                        valueColor = OnDanger,
                        valueStyle = Type.Body18B,
                    )
                    Spacer(Modifier.height(Dim.gapTight))
                }
                Prose(
                    "꼭 열어야 한다면 $guardianName 님에게 물어봐 주세요.",
                    style = Type.Body18.copy(color = OnDangerSecondary),
                )
            }

            if (linksInScroll && onDetail != null) {
                Spacer(Modifier.height(Dim.gapSection))
                TextAction("자세히 보기", onDetail, surface = ActionSurface.Danger)
            }
            Spacer(Modifier.height(Dim.gapScreen))
        }

        // ── 스크롤 밖 고정 액션 ──
        // 스크롤은 이 선에서 잘리고 "더 있어요"는 선 아래(고정 영역)에 선다 — 본문 다음 줄처럼 읽히지 않게(2026-09-27 검토).
        Box(Modifier.fillMaxWidth().height(Dim.ruleThin).background(OnDangerRule))
        MoreBelowHint(scroll, color = OnDangerSecondary)
        Spacer(Modifier.height(Dim.gapTight))
        PrimaryAction(
            label = "닫기",
            onClick = onClose,
            modifier = Modifier.padding(horizontal = Dim.gutter),
            surface = ActionSurface.Danger,
        )
        if (!linksInScroll && onDetail != null) {
            Spacer(Modifier.height(Dim.gapTight))
            TextAction("자세히 보기", onDetail, surface = ActionSurface.Danger)
        }
        Spacer(Modifier.height(Dim.screenBottom))
    }
}
