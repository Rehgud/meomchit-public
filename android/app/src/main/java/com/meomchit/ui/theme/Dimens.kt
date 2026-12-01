package com.meomchit.ui.theme

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 근거: DESIGN.md 1절(터치 60dp) · 4절(거터 20dp, 수직 간격 16dp 이상).
// 이 파일에 없는 dp 리터럴을 화면 코드에 직접 쓰지 않는다.
// (2026-09-08 검수: SignalMark·DetailSheet·StatRow 에 새어 있던 리터럴 6곳을 여기로 옮겼다 — C·F·G 절.)

object Dim {

    // ── A. 하드 제약. 변경 금지 ──────────────────────────────
    /** KS X 3253 6.5 b) 9mm = 56.7dp → 60dp. 모든 탭 가능 요소의 최소 가로·세로 */
    val touchMin = 60.dp
    /** 주요 버튼 높이 하한(DESIGN.md 1절). 고정 높이가 아니라 최소 높이다 */
    val buttonMinH = 64.dp
    /**
     * 좌우 거터. **화면 안 모든 텍스트의 왼쪽 끝이 정확히 이 좌표에 선다.**
     *
     * 폰에서는 [gutterMin] 그대로다. 넓은 화면(폴드 펼침·태블릿·가로)에서는 본문 열이 [contentMax] 를
     * 넘지 않도록 거터가 늘어나 열이 가운데 선다 — 경고색 면·배경은 그대로 화면 끝까지 칠해지고
     * 글자·버튼만 읽을 수 있는 폭에 모인다. 모든 화면이 이미 이 값 하나로 좌우를 잡으므로 레버도 이것 하나다.
     */
    val gutter: Dp
        @Composable @ReadOnlyComposable get() {
            val side = (LocalConfiguration.current.screenWidthDp.dp - contentMax) / 2
            // 양옆이 거터 두 배(40dp)도 안 남으면 가운데 세울 이유가 없다 — 폰처럼 쓴다. 문턱 근처에서 1~2dp 만
            // 들어오면 시트 옆·위험 바 옆에 실선 같은 틈이 생겼다(Ultra 펼침 + 아주 크게, 2026-09-27 검토).
            return if (side >= gutterMin * 2) side else gutterMin
        }
    val gutterMin = 20.dp

    /**
     * 본문 열의 최대 폭 = **Body18 글자 [contentMaxChars] 개**(한글 한 글자 ≈ 1em). 글자를 키우면 열도 같이
     * 넓어져 한 줄 글자 수가 유지된다. 폰 411dp 에서 한 줄 약 20자. Z Fold8 펼침(가로 약 930dp)에서 줄이 화면
     * 끝까지 50자 넘게 늘어나 다음 줄 첫머리를 놓치던 것을 막는다(2026-09-27).
     *
     * `560.sp.toDp()` 로 하지 않는 이유: 안드로이드 14 의 비선형 글꼴 배율은 큰 sp 를 거의 키우지 않아서
     * (100sp 이상은 배율 ≈ 1) 열이 글자 크기와 상관없이 560dp 에 묶였다(검토 워크플로 실측). 본문 글자 하나를
     * 먼저 dp 로 바꾸고 곱하면 본문이 실제로 커진 만큼 열도 커진다.
     */
    const val contentMaxChars = 31
    val contentMax: Dp
        @Composable @ReadOnlyComposable get() = with(LocalDensity.current) { Type.Body18.fontSize.toDp() } * contentMaxChars

    /** 넓은 화면에서 거터가 늘어난 만큼(폰에서는 0). 본문 열 바깥에 붙는 것 — 위험 행 세로 바·목록 구분선 오른쪽 끝 — 이 쓴다. */
    val gutterExtra: Dp
        @Composable @ReadOnlyComposable get() = gutter - gutterMin

    // ── B. 요소 간 수직 간격 — 값 4개. Spacer 에 이 4개 외의 숫자를 쓰지 않는다 ──
    //    배수 1.5 사다리(16→24→32→48). fontScale 2.0 에서 글자만 2배가 되어도
    //    "붙은 것 / 떨어진 것"의 구분이 살아남는 최소 간격비다.
    /** 같은 덩어리 안 — 제목↔부제, 근거 문장끼리, 버튼↔텍스트 링크 */
    val gapTight = 16.dp
    /** 블록 사이 — 통계 블록↔리스트, 도형↔제목 */
    val gapBlock = 24.dp
    /** 구역 사이 — 헤더 블록↔첫 섹션, 조판선 위아래 */
    val gapSection = 32.dp
    /** 화면 프레임 — 전면 경고 도형 위, 본문 끝↔하단 액션 최소 여백 */
    val gapScreen = 48.dp

    // ── C. 컴포넌트 내부값 — 간격이 아니다. B 집합의 예외를 여기에 **전부** 열거한다.
    //       "값이 4개뿐"이라 말하고 다른 숫자를 쓰는 것이 가장 흔한 자기모순이다.
    val padRow = 20.dp        // 리스트 행 상하 패딩
    val padButtonV = 20.dp    // 버튼 상하 패딩 (→ 실제 높이 fs1.0 에서 70dp)
    val padButtonH = 24.dp    // 버튼 좌우 패딩
    val padSheet = 20.dp      // Bottom Sheet · 근거 패널 내부 사방
    val badgeGap = 8.dp       // 신호 도형 ↔ 판정어 (배지 내부)
    val badgePadH = 10.dp     // 위험 배지 pill 좌우 — **레이아웃이 아니라 그림**이다(SignalBadge 참조)
    val badgePadV = 6.dp      // 위험 배지 pill 상하
    val dangerBarW = 4.dp     // 위험 리스트 행 좌측 세로 바 (본문 열 바로 바깥 · 폰에서 x=0 — 의도된 유일한 예외)
    val rowMinH = 76.dp       // 리스트 행 최소 높이(패딩 전)
    val markBarMin = 3.dp     // 팔각형 안 금지 막대의 최소 두께(작은 배지에서 사라지지 않게)
    val markStrokeMin = 2.5.dp // 삼각형 느낌표·원 획의 최소 두께

    // ── D. 선·테두리 — 두께 3종뿐 ──────────────────────────
    /** 정보를 나르는 선. 색 RuleStructural(3.03:1).
     *  (1f/density).dp 헤어라인은 채택하지 않았다 — 대상이 고령자다.
     *  1px 이 xxhdpi 에서 0.33dp 가 되면 노안에서 사라진다. 정교함보다 사용자를 택했다. */
    val ruleThin = 1.dp
    /** 조판선. 제목 아래·Bottom Sheet 상단. 색 RuleHeading */
    val ruleHeading = 2.dp
    /** 의미 있는 테두리 — 보조 버튼 외곽. 색 InkSecondary(6.69:1) */
    val borderAction = 1.5.dp

    // ── E. 반경 — 세 개뿐 ──────────────────────────────
    //    2026-10-25 개편(팀장: 팀원들이 "너무 단순하고 올드하다", 토스 같은 구획으로). 처음엔 "4dp 하나 — 0dp 는 시스템 오류
    //    다이얼로그 같고 8/12/16 은 템플릿 값"이라고 썼는데, 4dp 버튼이 흰 종이에 이어진 화면이 정확히 "올드하다"로 읽혔다.
    //    카드로 구획을 나누면 모서리가 묶음의 경계를 말한다 — 각진 카드는 표처럼, 둥근 카드는 한 덩어리처럼 읽힌다.
    /** 카드·시트 윗모서리 */
    val radiusCard = 20.dp
    /** 기본/보조 버튼·글자 크기 선택지 */
    val radiusButton = 14.dp
    /** 위험 배지 pill(그림) */
    val radiusBadge = 8.dp

    // ── E2. 카드 — 바탕(canvas) 위 흰 면. 그림자 없음(노안에서 경계를 흐린다) ──
    /** 카드 바깥 좌우 여백 = 카드 사이 간격. 폰에서 글자 왼쪽 끝 = 12 + 20 = 32dp */
    val cardMargin = 12.dp
    /** 카드 안쪽 사방 여백 */
    val cardPad = 20.dp

    /**
     * 카드의 좌우 바깥 여백. 넓은 화면(폴드 펼침)에서는 카드 안 글자 열이 본문 31자 폭([contentMax])을 넘지 않게
     * 늘어나 카드가 가운데 선다 — [gutter] 와 같은 규칙을 카드 단위로 적용한 것이다.
     */
    val cardSide: Dp
        @Composable @ReadOnlyComposable get() {
            val side = (LocalConfiguration.current.screenWidthDp.dp - contentMax - cardPad * 2) / 2
            return if (side > cardMargin) side else cardMargin
        }

    // ── F. 화면 프레임 ───────────────────────────────────
    val screenTop = 32.dp       // statusBars inset 아래
    val screenTopFull = 48.dp   // 전면 경고/차단 화면만
    val screenBottom = 32.dp    // navigationBars inset 위
    /** Bottom Sheet 최대 높이 비율. 꽉 차면 Scrim 이 사라져 새 화면으로 읽힌다(APP_UX_SPEC S4) */
    const val sheetMaxRatio = 0.85f

    // ── G. 신호 도형 — dp 상수가 아니다. sp 에서 환산한다(SignalMark 참조) ──
    /** 리스트 배지·통계 옆 도형. fs1.0 → 24dp / fs2.0 → 48dp */
    val markBadgeSp: TextUnit = 24.sp
    /** 홈 상태 블록의 도형 — 목록(24) < 홈의 답(40) < 전면 경고(96) 세 단계 */
    val markStatusSp: TextUnit = 40.sp
    /** 전면 경고·차단 화면의 히어로 도형 */
    val markHeroSp: TextUnit = 96.sp
    /** 큰 fontScale(compact)에서의 히어로 도형 — 폭 상한(markHeroMaxRatio)과 함께 쓴다 */
    val markHeroCompactSp: TextUnit = 64.sp
    /** 근거 문장 불릿("·") 열의 폭. sp 라 글자와 같이 커진다 — 둘째 줄이 본문 첫 글자 아래에 선다 */
    val bulletColSp: TextUnit = 14.sp
    /** 히어로 도형 상한. 화면 폭의 35%. fontScale 2.0 에서 도형이 화면을 먹는 것을 막되,
     *  고정 dp 상한을 두지 않아 도형이 글자와 함께 계속 커진다 */
    const val markHeroMaxRatio = 0.35f
}

/**
 * DESIGN.md 6절: Modifier.minimumInteractiveComponentSize() 는 48dp 기준이라 쓰지 않는다.
 * material3 의존성이 없으므로 그 API 자체가 존재하지도 않는다.
 *
 * sizeIn 이 아니라 defaultMinSize 다 — sizeIn 의 min 은 부모 maxHeight 에 **에러 없이 조용히 잘린다.**
 */
fun Modifier.tapTarget(): Modifier =
    this.defaultMinSize(minWidth = Dim.touchMin, minHeight = Dim.touchMin)
