package com.meomchit.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.OnDanger
import com.meomchit.ui.theme.SurfaceCaution
import com.meomchit.ui.theme.compactHeight
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.Color
import com.meomchit.ui.theme.DangerSurface
import com.meomchit.ui.theme.InkOnCaution
import com.meomchit.ui.theme.LocalPalette

/**
 * 신호 도형 3개. **앱 전체의 그래픽이 이것뿐이다** — 이모지 0개, 벡터 에셋 0개,
 * 아이콘 라이브러리 의존성 0개. 전부 Canvas Path 좌표 계산이다.
 *
 * 이모지를 배제한 근거 3가지:
 *  1. ⛔ 는 삼성 기본 폰트에서 원형으로 바뀌어 팔각형 정체성이 사라진다 — 데모 기기에서 실제로 터진다.
 *  2. 이모지는 sp 연동이 안 돼 fontScale 2.0 에서 글자만 커지고 도형은 그대로 남는다.
 *  3. 흑백 변환 시 회색 덩어리가 되어 daltonizer 단색 검증을 통과하지 못한다.
 *
 * 색을 다 빼도 정보가 남도록 **구분 채널을 3개** 둔다 (DESIGN.md 3절: 색 단독 전달 금지):
 *  형태(팔각/삼각/원) · 채움(면/면/선) · 판정어 텍스트.
 *
 * 잉크 면적이 경보 강도 순으로 단조 감소한다 — 0.828 : 0.433 : 0.283 S² (1 : 0.52 : 0.34).
 * 이건 사후 정당화가 아니라 계산 결과다. "채워진 팔각형과 채워진 원은 흑백에서 거의
 * 구분되지 않는다"는 실제 문제를 풀려고 채움 여부를 세 번째 채널로 삼았더니
 * 잉크량이 그대로 경보 강도가 됐다.
 *
 * 세 도형의 bounding box 폭을 정확히 S 로 통일한다 — 세로 목록에서 눈이 비교하는 것은
 * 면적이 아니라 폭이고, 폭이 같아야 왼쪽 정렬선이 흔들리지 않는다.
 */
enum class Signal { DANGER, CAUTION, SAFE }

/** 판정어. 색+도형+텍스트 3중 표시의 텍스트 축. */
val Signal.label: String
    get() = when (this) {
        Signal.DANGER -> "위험"
        Signal.CAUTION -> "주의"
        Signal.SAFE -> "안전"
    }

/** 리스트 배지·홈 통계 기준 크기. fs1.0 → 24dp / fs2.0 → 48dp. 값은 [Dim.markBadgeSp]. */
val badgeMarkSp: TextUnit get() = Dim.markBadgeSp

/**
 * 크기를 dp 상수가 아니라 sp 에서 환산한다.
 * "글꼴 200% 설정에서 텍스트만 커지고 아이콘은 24dp 에 머문다"는 흔한 실패를 구조적으로 막는다.
 */
@Composable
fun markSize(markSp: TextUnit): Dp = with(LocalDensity.current) { markSp.toDp() }

/**
 * 전면 경고/차단 화면용 큰 도형.
 * 고정 dp 상한이 아니라 화면 폭 비례 상한이라 도형이 글자와 함께 계속 커진다.
 * 360dp 폰 기준 fs1.0 → 96dp / fs2.0 → 126dp(상한).
 */
@Composable
fun heroMarkSize(): Dp = capped(markSize(if (compactHeight) Dim.markHeroCompactSp else Dim.markHeroSp))

/**
 * 홈 상태 블록용 도형. 목록(24) < 홈의 답(40) < 전면 경고(96) — 세 단계.
 * 2026-09-08: 홈의 초록 원이 목록 행 배지와 같은 24dp 라 "답"이 "항목"과 같은 층에 있었다.
 */
@Composable
fun statusMarkSize(): Dp = capped(markSize(Dim.markStatusSp))

@Composable
private fun capped(raw: Dp): Dp {
    val cap = (LocalConfiguration.current.screenWidthDp * Dim.markHeroMaxRatio).dp
    return if (raw < cap) raw else cap
}

/**
 * @param inverted 신호색 **전면 배경 위**에 그릴 때 true. Path 코드는 같고 색만 바꿔 끼운다.
 *   - 위험(#8E0000 면): 팔각형을 흰색으로, 금지 막대를 #8E0000 으로 (9.77:1)
 *   - 주의(#F0A500 면): 삼각형을 먹으로, 느낌표를 #F0A500 으로 (8.36:1)
 *
 *   반전하지 않으면 도형이 배경에 묻힌다 — `#C77F00` 삼각형은 `#F0A500` 면 위에서
 *   1.56:1 로 사실상 보이지 않는다.
 */
@Composable
fun SignalMark(
    signal: Signal,
    size: Dp,
    modifier: Modifier = Modifier,
    inverted: Boolean = false,
) {
    // 도형은 TalkBack 에서 침묵한다. 부모 행이 판정어를 대신 읽는다.
    // ⚠️ 이걸 걸었다면 그 행에 판정어 텍스트가 반드시 있어야 한다 — 코드리뷰 체크 항목.
    // 색은 그리기 전에 받아 둔다 — 종이 위 색은 라이트/다크 두 벌이라 @Composable 에서만 읽힌다(Color.kt).
    // 신호 전면 위(inverted)는 면이 두 모드에서 같으므로 고정색이다.
    val palette = LocalPalette.current
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        when (signal) {
            Signal.DANGER ->
                if (inverted) drawDangerOctagon(fill = OnDanger, bar = DangerSurface)
                else drawDangerOctagon(fill = palette.signalDanger, bar = palette.dangerGlyph)
            Signal.CAUTION ->
                if (inverted) drawCautionTriangle(fill = InkOnCaution, glyph = SurfaceCaution)
                else drawCautionTriangle(fill = palette.signalCaution, glyph = InkOnCaution)
            Signal.SAFE -> drawSafeCircle(palette.signalSafe)
        }
    }
}

/**
 * 정팔각형 — 정지 표지 방향(윗변이 수평).
 *
 * 첫 꼭짓점을 22.5° 에 둔다. 0° 에서 시작하면 다이아몬드처럼 서서 정지 표지로 읽히지 않는다.
 * across-flats(마주보는 변 사이 거리) = S 가 되는 외접원 반지름:
 *   R = S / (2·cos22.5°) = S / 1.847759 = 0.541196·S
 * k=5↔k=6 이 y=−0.5S 에서 수평 윗변을, k=1↔k=2 가 수평 밑변을 만든다. bbox 는 정확히 S×S.
 */
private fun DrawScope.drawDangerOctagon(fill: Color, bar: Color) {
    val s = size.minDimension
    val cx = size.width / 2f
    val cy = size.height / 2f
    val r = s / 1.847759f

    val path = Path()
    for (k in 0 until 8) {
        val a = Math.toRadians(22.5 + 45.0 * k)
        val x = cx + r * cos(a).toFloat()
        val y = cy + r * sin(a).toFloat()
        if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color = fill)

    // 내부 금지 막대 — 흑백에서도 '정지'로 읽히게. 폭 0.60S × 높이 0.15S, 반경 0.
    // 검산: 팔각형은 |Δy| ≤ 0.2071S 구간에서 폭이 정확히 S 다.
    //       막대 반높이 0.075S < 0.2071S, 반폭 0.30S < 0.50S → 여유 있게 안쪽.
    val barH = maxOf(s * 0.15f, Dim.markBarMin.toPx())
    drawRect(
        color = bar,
        topLeft = Offset(cx - s * 0.30f, cy - barH / 2f),
        size = Size(s * 0.60f, barH),
    )
}

/**
 * 정삼각형(꼭짓점 위) + 느낌표.
 *
 * b(밑변) = S, h = (√3/2)·b = 0.8660254·S. bbox 중심을 상자 중심에 맞춘다.
 * 모서리 둥글림: 실제 도로 주의표지가 정삼각 900mm 에 약 40mm(4.4%) 라운드를 준다.
 * 유효 반경 0.045·b, 60° 내각의 접선 물러남 t = r·cot30° = 1.732·r → t = 0.078·b.
 * 이 라운드가 없으면 클립아트 단검처럼 보인다.
 */
private fun DrawScope.drawCautionTriangle(fill: Color, glyph: Color) {
    val s = size.minDimension
    val cx = size.width / 2f
    val cy = size.height / 2f
    val b = s
    val h = 0.8660254f * b
    val top = cy - h / 2f

    val v = listOf(
        Offset(cx, top),                    // apex
        Offset(cx + b / 2f, top + h),       // bottom-right
        Offset(cx - b / 2f, top + h),       // bottom-left   (시계방향)
    )
    val t = 0.078f * b
    val path = Path()
    for (i in 0 until 3) {
        val cur = v[i]
        val prev = v[(i + 2) % 3]
        val next = v[(i + 1) % 3]
        val uIn = (prev - cur) / (prev - cur).getDistance()
        val uOut = (next - cur) / (next - cur).getDistance()
        val pIn = cur + uIn * t
        val pOut = cur + uOut * t
        if (i == 0) path.moveTo(pIn.x, pIn.y) else path.lineTo(pIn.x, pIn.y)
        // 꼭짓점을 제어점으로 쓴다. 60° 에서 원호와 육안 구분이 안 된다.
        path.quadraticTo(cur.x, cur.y, pOut.x, pOut.y)
    }
    path.close()
    drawPath(path, color = fill)

    // 느낌표 색은 흰색이 아니라 먹(#1A1A1A)이다.
    // 흰색은 #C77F00 위에서 3.25:1 이지만 먹은 5.36:1 — 대비를 1.65배 벌면서
    // 검정-앰버라는 경고 표지 관례에도 맞는다.
    // 반전(앰버 면 위)일 때는 정확히 뒤집는다: 먹 삼각형 + 앰버 느낌표(8.36:1).
    // 다크 모드에서도 느낌표는 먹이다 — 밝은 글자색(#EDEDED)은 #C77F00 위에서 대비가 떨어진다.
    // 검산: 점 하단 top+0.907h 에서 삼각형 반폭 0.4535b > 점 반폭 0.055b → 안쪽.
    val w = maxOf(b * 0.11f, Dim.markStrokeMin.toPx())
    drawRect(glyph, Offset(cx - w / 2f, top + h * 0.36f), Size(w, h * 0.32f))
    drawRect(glyph, Offset(cx - w / 2f, top + h * 0.78f), Size(w, w))
}

/**
 * 원 + 체크 — 선만 그린다(채우지 않는다). 잉크 면적 0.283 S² 로 셋 중 가장 가볍다.
 *
 * 끝 처리를 Round 가 아니라 Butt + Miter 로 둔 것도 규칙이다 —
 * 이 시스템 전체에 둥근 끝이 없다.
 * 검산: 체크 세 점의 중심거리 0.222S/0.199S/0.288S, 획 반두께 0.05S 를 더해도 0.338S < 0.40S.
 */
private fun DrawScope.drawSafeCircle(color: Color) {
    val s = size.minDimension
    val cx = size.width / 2f
    val cy = size.height / 2f
    val sw = maxOf(s * 0.10f, Dim.markStrokeMin.toPx())

    drawCircle(
        color = color,
        radius = s / 2f - sw / 2f,
        center = Offset(cx, cy),
        style = Stroke(width = sw, cap = StrokeCap.Butt),
    )
    val check = Path().apply {
        moveTo(cx - s * 0.22f, cy + s * 0.03f)
        lineTo(cx - s * 0.06f, cy + s * 0.19f)
        lineTo(cx + s * 0.24f, cy - s * 0.16f)
    }
    drawPath(
        check,
        color = color,
        style = Stroke(width = sw, cap = StrokeCap.Butt, join = StrokeJoin.Miter),
    )
}
