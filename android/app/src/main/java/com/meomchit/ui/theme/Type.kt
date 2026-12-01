@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.meomchit.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meomchit.R

// 근거: DESIGN.md 2절. 본문 18sp / 행간 1.5배 / 14sp 이하 금지 / Caption 16sp 하한.
//
// 서체: Pretendard v1.3.9 variable (OFL). 원본 무수정 번들.
//   서브셋하지 않는다 — detailReasons·문자 원문은 서버/발신자가 보내는 통제 불가 문자열이라
//   범위 밖 음절이 오면 시연 화면에 두부(▯)가 뜬다. 13% 용량 절감의 대가로는 너무 크다.
//   폴백으로 시스템(Noto Sans CJK KR)을 두지만, 시스템에는 한글 Bold 파일 자체가 없어
//   Hero 36sp 가 synthetic bold 로 뭉개진다. 그래서 번들을 택했다.
//
// 규율 5가지
//  1. 굵기는 400 과 700 두 개뿐. 500·600 은 팔레트에 없다. 더 강조하려면 굵기가 아니라 크기를 올린다.
//  2. 행간은 예외 없이 1.5배.
//  3. 자간은 전부 0. 유일한 예외는 워드마크 +0.08em. 저시력 가독성은 자간을 좁힐 때 나빠지고,
//     DESIGN.md 에 자간 근거가 없다. 근거 없는 값을 넣느니 0 으로 둔다.
//  4. 인접 두 스타일은 최소 4sp 차이. 2sp 차이는 고령 시력에서 같은 크기로 읽히고,
//     그게 "모든 글자가 비슷하다"의 정체다.
//  5. **한글은 어절 단위로 꺾는다.** 기본 줄바꿈은 음절 사이 아무 데서나 자르므로
//     "설정했어 / 요." "없 / 어요." 가 실제 스크린샷에 나왔다(2026-09-08 검수). 소리 내어
//     읽는 사용자에게 어절 절단은 오독이다. 아래 LineBreak 설정은 보조이고, 보장은
//     `component/Prose` 가 한다(어절 안에 WORD JOINER) — 산문은 BasicText 가 아니라 Prose 로 그린다.

/**
 * ⚠️ variationSettings 를 반드시 명시한다.
 * 생략하면 코틀린이 4-arg 오버로드를 고르고 그 구현이 variationSettings 를 빈 값으로
 * 하드코딩해서 wght 축이 적용되지 않는다 — 400 아웃라인 + synthetic bold 가 되는데
 * 빌드는 성공하고 "볼드처럼 보이기"까지 해서 알아채기 어렵다.
 */
private fun pretendard(weight: Int) = Font(
    resId = R.font.pretendard_variable,
    weight = FontWeight(weight),
    style = FontStyle.Normal,
    loadingStrategy = FontLoadingStrategy.Blocking,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Pretendard = FontFamily(pretendard(400), pretendard(700))

// 이 두 줄이 없으면 한글 블록마다 상하 여백이 제각각 붙어
// Spacer 16/24/32/48 사다리가 화면에서 실제 값으로 나타나지 않는다.
private val CommonPlatform = PlatformTextStyle(includeFontPadding = false)
private val CommonLineHeight = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
)

/**
 * 어절 단위 줄바꿈. `WordBreak.Phrase` 는 API 33+ 에서 `LINE_BREAK_WORD_STYLE_PHRASE` 로
 * 매핑되고 한국어에 실제로 듣는다 — Android 14 에뮬레이터에서 "확인할 수 / 없어요."
 * "기본 브라우저로 / 설정해 주세요." 로 재촬영해 확인했다. API 26~32 는 조용히 기본
 * 동작(음절 단위)으로 떨어진다. 시연 기기는 Android 14 다.
 *
 * 전부 HighQuality 다. 제목·리드에 Balanced 를 썼다가 어절이 잘려 되돌렸다(아래 주석).
 */
private val BreakBody = LineBreak(
    strategy = LineBreak.Strategy.HighQuality,
    strictness = LineBreak.Strictness.Normal,
    wordBreak = LineBreak.WordBreak.Phrase,
)
// ⚠️ Balanced 를 쓰지 않는다. 2026-09-09 G2 실측: Balanced + Phrase 는 두 줄 제목을 "위 / 험한"으로 어절 중간에서
// 잘랐다(균등 분배가 어절 보존보다 우선했다). HighQuality + Phrase 만 어절을 지킨다 — 본문과 같은 값으로 통일.
private val BreakHeading = LineBreak(
    strategy = LineBreak.Strategy.HighQuality,
    strictness = LineBreak.Strictness.Normal,
    wordBreak = LineBreak.WordBreak.Phrase,
)

private fun base(
    size: Int,
    lineHeight: Int,
    weight: FontWeight,
    letterSpacing: TextUnit = 0.sp,
    features: String? = null,
    lineBreak: LineBreak = BreakBody,
) = TextStyle(
    fontFamily = Pretendard,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing,
    fontFeatureSettings = features,
    platformStyle = CommonPlatform,
    lineHeightStyle = CommonLineHeight,
    lineBreak = lineBreak,
)

object Type {
    /** 36/700/54 — 전면 경고·차단 제목 **그리고 홈의 상태 답("모두 안전해요")**.
     *  maxLines 를 걸지 않는다(서버 title 은 길이 미지수). 2026-09-08: 홈의 답은 통계 숫자(32sp)보다
     *  커야 한다 — 앱을 연 이유에 먼저 답하는 글자가 화면에서 가장 큰 글자여야 한다. */
    val Hero36 = base(36, 54, FontWeight.W700, lineBreak = BreakHeading)

    /** 32/700/48/tnum — 홈 통계 숫자 전용. 12↔9 로 바뀌어도 자리가 흔들리지 않는다 */
    val Metric32 = base(32, 48, FontWeight.W700, features = "tnum")

    /** 통계 숫자 뒤 단위("건")의 크기. Metric32 의 부속값이라 여기 둔다 */
    val metricUnitSize: TextUnit = 20.sp

    /** 28/700/42 — 화면 제목·관문 헤드라인("아직 문자를 검사할 수 없어요") · 상세 시트 제목 */
    val Title28 = base(28, 42, FontWeight.W700, lineBreak = BreakHeading)

    /** 22/400/33 — summaryMessage 전용. 화면당 정확히 1개 */
    val Lead22 = base(22, 33, FontWeight.W400, lineBreak = BreakHeading)

    /** 20/700/30 — 섹션 제목 · 리스트 행 제목 · 버튼 라벨 · 🔴 확인 질문. 한 토큰, 네 용도 */
    val Label20 = base(20, 30, FontWeight.W700)

    /** 18/400/27 — 본문·detailReasons·목록. 앱 기본값이자 하한 */
    val Body18 = base(18, 27, FontWeight.W400)

    /** 18/700/27 — **판정어("위험"/"주의"/"안전")** · 사람 이름 · 독립 텍스트 액션.
     *  판정어는 색+도형+텍스트 3중 표시의 텍스트 축이므로 16sp 로 내리지 않는다.
     *  행 안의 표지("자세히 보기")는 이걸 쓰지 않는다 — RecordRow 참조. */
    val Body18B = base(18, 27, FontWeight.W700)

    /** 16/400/24 — 시각·메타·확인 번호·"더 있어요" 표지 **전용**. 시스템 최저값.
     *  문장 두 개짜리 상태 안내는 여기 두지 않는다(Body18) — 2026-09-08 홈 서버 없음 안내를 올렸다 */
    val Caption16 = base(16, 24, FontWeight.W400, features = "tnum")

    /** 18/700/27/+0.08em(=1.44sp) — 워드마크 "멈칫" 전용. 앱 전체 유일한 양수 자간 */
    val Wordmark18 = base(18, 27, FontWeight.W700, letterSpacing = 1.44.sp)
}

/**
 * fontScale 분기는 임계값 하나만 쓴다. 1.5/1.6/1.9 를 섞지 않는다 — 검증 대상만 늘어난다.
 * compact 이면 가로 2단 배치를 전부 세로 스택 + 좌측 거터 정렬로 떨군다.
 *
 * **폭 축이다.** 본문 31자 열이 온전히 들어가는 넓은 화면(폴드 펼침)에서는 글자가 커도 열이 넓어
 * 2단이 들어간다 — 거기서 쌓으면 이미 모자란 세로만 더 쓴다(2026-09-27 검토).
 */
val compact: Boolean
    @Composable get() = LocalDensity.current.fontScale >= LARGE_FONT &&
        // 실제로 쓸 수 있는 열이 본문 31자 열보다 좁을 때만 쌓는다. 가운데 세우기 문턱(양옆 40dp)으로 가르면 Ultra 펼침은
        // 709dp 열에서 쌓고 Fold8 펼침은 707dp 열에서 안 쌓는 역전이 났다(2026-09-27 코드리뷰).
        LocalConfiguration.current.screenWidthDp.dp - Dim.gutterMin * 2 < Dim.contentMax

private const val LARGE_FONT = 1.4f

/**
 * **세로가 빠듯한가.** 글자가 크거나(≥ 1.4) 화면 자체가 낮을 때 — Z Fold8 펼침(4:3 가로)·16:10 커버·
 * Fold8 Ultra 펼침(작업표시줄 때문에 728dp)·폰 가로 모드. 고정 액션 영역(닫기+보조 링크 2개 ≈ 280dp)이 쓸 수
 * 있는 높이의 35% 를 넘으면 제목 다음이 바로 버튼이고 근거가 한 줄도 안 보인다. 그래서 보조 링크를 스크롤
 * 안으로 내리고, 머리 여백과 히어로 도형을 줄인다.
 *
 * [compact] 와 축이 다르다 — 가로 2단을 세로로 쌓는 건 **폭** 문제라 [compact] 가 맡는다. 높이가 낮은 화면에서
 * 행을 세로로 쌓으면 모자란 세로를 더 쓴다. 문턱 [COMPACT_HEIGHT] 는 시스템 막대를 뺀 높이(screenHeightDp)다(280 / 0.35). 실측(2026-09-27): 기준 폰 Pixel 6 842 · Ultra 커버 887 → 그대로,
 * Ultra 펼침 728 · Fold8 커버 598~687 · Fold8 펼침 517~599 → 빠듯. **갤럭시 S 기본 크기(360×780dp)도 빠듯 쪽이다**
 * (추정 약 704~728 — 실기기 미확인). 720 이던 문턱에서는 내비게이션 방식(버튼/제스처)에 따라 배치가 갈렸을 것이다.
 */
val compactHeight: Boolean
    @Composable get() {
        val fs = LocalDensity.current.fontScale
        // 높이를 글자 배율로 나누지 않는다 — 고정 영역은 대부분 dp 하한(버튼 64·터치 60·간격)이라 ×1.3 까지 거의 안 변한다.
        // 나누면 "작게"(0.875)에서 빠듯한 갤럭시 S 가 넉넉한 쪽으로, "크게"(1.15)에서 넉넉한 Pixel 6 이 빠듯한 쪽으로
        // 뒤집혔다(2026-09-27 코드리뷰). 큰 글자는 앞 조건이 따로 맡는다.
        return fs >= LARGE_FONT || LocalConfiguration.current.screenHeightDp < COMPACT_HEIGHT
    }

private const val COMPACT_HEIGHT = 800

/**
 * 전면 경고 화면에서 신호 도형을 제목 **옆**에 둘까 — 세로가 빠듯하고([compactHeight]) 화면이 가로로 넓을 때.
 * Z Fold8 펼침(4:3 가로)·커버를 돌린 가로·폰 가로. 좁은 세로 화면에서 옆에 두면 제목 줄만 늘어난다.
 */
val heroBesideTitle: Boolean
    @Composable get() = compactHeight && LocalConfiguration.current.run { screenWidthDp > screenHeightDp }
