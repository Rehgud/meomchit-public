package com.meomchit.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

// 근거: docs/app/DESIGN.md 3절. 대비율 주석은 WCAG 상대휘도 공식으로 계산한 값이다.
// 색을 하나 추가할 때마다 대비 주석을 하나 추가한다. 주석 없는 색은 머지하지 않는다.
//
// ## 두 벌이다 — 휴대폰 설정(라이트/다크)을 따른다 (2026-10-25 팀장 요청)
// 종이(흰 면) 위의 색은 [Palette] 로 라이트·다크 두 벌을 두고, 화면은 `Ink`·`Paper` 처럼 이름만 부른다 —
// 값은 [ProvidePalette] 가 시스템 설정으로 고른다. 그래서 이 이름들은 @Composable 안에서만 읽힌다
// (DrawScope 람다 안에서 읽으려면 바깥에서 먼저 val 로 받아 둔다).
// **신호 전면 면(위험 #8E0000 · 주의 #F0A500)과 그 위의 색은 한 벌이다** — 면이 곧 메시지라 두 모드에서 같아야 하고,
// 그 위 글자 대비는 면이 정하지 모드가 정하지 않는다. 아래 "고정" 절의 값은 모드와 상관없다.
// 다크 팔레트도 라이트와 같이 순회색(R=G=B)이다 — 파란기·초록기가 섞이면 신호 3색과 미묘하게 싸운다.

@Immutable
data class Palette(
    /** 본문·제목·기본 버튼 면. 라이트 17.40:1 · 다크 #EDEDED on #1E1E1E 14.24:1 (AAA) */
    val ink: Color,
    /** 보조 문장·시각·라벨. 라이트 6.69:1 · 다크 #A8A8A8 on #1E1E1E 7.01:1 */
    val inkSecondary: Color,
    /** AA 최저선. 라이트 4.54:1 · 다크 #8C8C8C on #1E1E1E 4.96:1. 이보다 흐린 회색은 글자에 쓰지 않는다 */
    val inkDisabled: Color,
    /** 카드·시트·버튼 글자(먹 면 위). 라이트 흰색 · 다크 #1E1E1E */
    val paper: Color,
    /**
     * 카드 뒤 바탕. 라이트 #F2F2F2 · 다크 #121212 — 카드와 1.12:1(두 모드 같음).
     * **이 경계는 정보가 아니다.** 카드는 묶음을 보일 뿐이고, 무엇이 눌리는지는 버튼 면·밑줄·"›" 가 3:1 이상으로 말한다.
     * 초기 백내장으로 경계가 사라져도 화면은 지금의 흰 종이 한 장(간격으로 나뉜 구역)으로 돌아갈 뿐 길을 잃지 않는다.
     */
    val canvas: Color,
    /** 정보를 나르는 선(목록 구분선·고정 영역 선). 라이트 #949494 3.03:1 · 다크 #6E6E6E on #1E1E1E 3.27:1 */
    val ruleStructural: Color,
    /** 조판선 2dp. 본문색과 값이 같지만 용도가 달라 분리한다 */
    val ruleHeading: Color,
    /** 기본 버튼(먹 면) 눌림. 라이트 #5C5C5C(Ink 대비 2.60:1) · 다크 #BDBDBD(그 위 글자 8.87:1) */
    val pressedDark: Color,
    /** 카드 면(목록 행·보조 버튼) 눌림. 라이트 #F0F0F0 · 다크 #2C2C2C(그 위 보조 글자 5.87:1) */
    val pressedLight: Color,
    /** 시트(S4) 뒤 */
    val scrim: Color,
    /**
     * 종이 위 위험 표지(배지 글자·통계 숫자·팔각형·위험 행 세로 바). 라이트 #8E0000 9.77:1 —
     * 다크에서 #8E0000 은 #1E1E1E 위 1.71:1 로 사라진다 → #FF8A80 7.30:1. 앱에서 글자에 쓰는 유일한 유채색이다.
     */
    val signalDanger: Color,
    /** 위험 배지 pill 면. 라이트 #FBEDED(그 위 위험 글자 8.58:1) · 다크 #3A1E1E(#FF8A80 6.64:1) */
    val dangerTint: Color,
    /** 팔각형 안 금지 막대. 도형색과 대비가 나야 한다 — 라이트 흰색 · 다크 카드색 #1E1E1E(#FF8A80 위 7.30:1) */
    val dangerGlyph: Color,
    /** 종이 위 삼각형 채움·배지 전용. **글자색으로 쓰지 않는다.** 라이트 3.25:1 · 다크 #1E1E1E 위 5.13:1(같은 값) */
    val signalCaution: Color,
    /** 원 스트로크 전용. **글자색으로 쓰지 않는다.** 라이트 3.41:1 · 다크 #1E1E1E 위 4.89:1(같은 값) */
    val signalSafe: Color,
)

val LightPalette = Palette(
    ink = Color(0xFF1A1A1A),
    inkSecondary = Color(0xFF5C5C5C),
    inkDisabled = Color(0xFF767676),
    paper = Color(0xFFFFFFFF),
    canvas = Color(0xFFF2F2F2),
    ruleStructural = Color(0xFF949494),
    ruleHeading = Color(0xFF1A1A1A),
    pressedDark = Color(0xFF5C5C5C),
    pressedLight = Color(0xFFF0F0F0),
    scrim = Color(0x991A1A1A),
    signalDanger = Color(0xFF8E0000),
    dangerTint = Color(0xFFFBEDED),
    dangerGlyph = Color(0xFFFFFFFF),
    signalCaution = Color(0xFFC77F00),
    signalSafe = Color(0xFF2E9E5B),
)

val DarkPalette = Palette(
    ink = Color(0xFFEDEDED),
    inkSecondary = Color(0xFFA8A8A8),
    inkDisabled = Color(0xFF8C8C8C),
    paper = Color(0xFF1E1E1E),
    canvas = Color(0xFF121212),
    ruleStructural = Color(0xFF6E6E6E),
    ruleHeading = Color(0xFFEDEDED),
    pressedDark = Color(0xFFBDBDBD),
    pressedLight = Color(0xFF2C2C2C),
    scrim = Color(0x99000000),
    signalDanger = Color(0xFFFF8A80),
    dangerTint = Color(0xFF3A1E1E),
    dangerGlyph = Color(0xFF1E1E1E),
    signalCaution = Color(0xFFC77F00),
    signalSafe = Color(0xFF2E9E5B),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

/** 휴대폰의 라이트/다크 설정을 따른다. [ProvideTextSize] 가 감싼다 — 액티비티마다 따로 부를 일이 없다. */
@Composable
fun ProvidePalette(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPalette provides if (isSystemInDarkTheme()) DarkPalette else LightPalette, content = content)
}

val Ink: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.ink
val InkSecondary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.inkSecondary
val InkDisabled: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.inkDisabled
val Paper: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.paper
val Canvas: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.canvas
val RuleStructural: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.ruleStructural
val RuleHeading: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.ruleHeading
val PressedDark: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.pressedDark
val PressedLight: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.pressedLight
val Scrim: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.scrim
val SignalDanger: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.signalDanger
val DangerTint: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.dangerTint
val SignalCaution: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.signalCaution
val SignalSafe: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.signalSafe

// ── 고정 — 신호 전면 면과 그 위. 두 모드에서 같다 ─────────────────────

/** 🔴 전면 배경(S3·S5·G2). 흰 글자 9.77:1 (AAA). 종이 위 위험 표지는 [SignalDanger] 다(다크에서 값이 다르다). */
val DangerSurface = Color(0xFF8E0000)

/**
 * 🟡 주의 **전면 배경 전용**. 먹(#1A1A1A) 글자와 8.36:1 (AAA).
 *
 * 왜 [SignalCaution] 을 면으로 쓰지 않나: `#C77F00` 위의 먹 글자는 5.36:1 로
 * AA 는 넘지만 앱에서 **가장 약한 텍스트**가 된다. 한 톤 밝히면 8.36:1 로 올라간다.
 * 반대로 이 색은 **흰 배경 위에서 2.08:1** 이라 배지·아이콘으로 쓸 수 없다 — 앰버가 두 톤인 이유다.
 */
val SurfaceCaution = Color(0xFFF0A500)

/** 주의 면 위의 먹. 다크 모드에서도 먹이다(앰버 위 흰 글자는 2.08:1). 글자·삼각형·기본 버튼 면 */
val InkOnCaution = Color(0xFF1A1A1A)

/** 주의 면 위 기본 버튼(먹 면) 눌림. 먹 대비 2.60:1, 그 위 흰 글자 6.69:1 */
val InkOnCautionPressed = Color(0xFF5C5C5C)

/** 주의 전면 배경 위 보조 문장. #F0A500 대비 4.94:1 (AA). 회색은 앰버 위에서 3.21:1 로 떨어져 쓸 수 없다 */
val OnCautionSecondary = Color(0xFF5A3A00)

/** 주의 전면 배경 위 선. 먹 50%. 비텍스트라 4.18:1 로 충분하다. */
val OnCautionRule = Color(0x801A1A1A)

/** 주의 전면 배경 위 텍스트 액션 눌림. 먹 12% 알파 → 합성 ≈#D69403, 위 먹 글자 6.71:1 (AA 유지). */
val OnCautionPressedText = Color(0x1F1A1A1A)

/**
 * 주의 전면 위 근거 묶음 면. 흰 30% → 합성 #F5C04D. 면보다 **밝게** 둬서 그 위 먹 글자가 8.36 → 10.38:1 로 오른다
 * (보조 갈색 6.14:1). 어둡게(먹 8%) 두면 보조 갈색이 4.31:1 로 AA 아래로 떨어진다.
 */
val OnCautionPanel = Color(0x4DFFFFFF)

/** on #8E0000 = 9.77:1 (AAA). 제목·본문·반전 버튼 면·팔각형 채움 */
val OnDanger = Color(0xFFFFFFFF)

/** on #8E0000 = 7.52:1 (AAA). 보조 문장·텍스트 링크·워드마크 */
val OnDangerSecondary = Color(0xFFFFD9D9)

/** 흰 50% 알파. #8E0000 위 합성 ≈#C68080 → 3.16:1 (비텍스트 통과). 위험 화면의 조판선·구분선 */
val OnDangerRule = Color(0x80FFFFFF)

/** 위험 화면 반전 버튼(흰 면) 눌림. 흰색 대비 1.70:1, 이 면 위 #8E0000 글자 5.73:1 로 AA 유지 */
val OnDangerPressed = Color(0xFFF2B8B8)

/** 위험 전면 배경 위 텍스트 액션 눌림. 흰 20% 알파 → 합성 ≈#A53333, 위 #FFD9D9 글자 5.18:1 (AA) */
val OnDangerPressedText = Color(0x33FFFFFF)

/**
 * 위험 전면 위 근거 묶음 면. 먹 16% → 합성 #770000. 면보다 **어둡게** 둬서 흰 글자가 9.77 → 11.77:1,
 * 보조 #FFD9D9 가 9.07:1 로 오른다. 묶음 면은 글자를 약하게 만들면 안 된다.
 */
val OnDangerPanel = Color(0x29000000)

// 유채색은 신호 3색과 그 파생뿐이다. **브랜드 컬러 없음** — 기본 버튼이 먹이라 그 자리가 비어 있고,
// 그 자리는 판정이 있을 때만 신호 3색이 차지한다. 색을 특별하게 만드는 건 색 자체가 아니라 색이 없는 대부분의 화면이다.

/**
 * 종이 면 화면(홈·확인 중·🟢·스캐너)의 시스템 바. 휴대폰이 다크면 밝은 아이콘·어두운 바탕이다.
 * 신호 전면 화면은 면 색에 직접 맞춘다(WarnActivity·GuardianAlertActivity).
 */
fun ComponentActivity.edgeToEdgeOnPaper() {
    val style = SystemBarStyle.auto(LightPalette.canvas.toArgb(), DarkPalette.canvas.toArgb())
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
}
