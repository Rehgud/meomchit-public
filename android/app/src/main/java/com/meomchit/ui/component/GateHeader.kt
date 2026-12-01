package com.meomchit.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.meomchit.policy.ProtectionGate
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Type

/**
 * 관문 버튼을 누르고 돌아온 직후 홈이 알아야 하는 것. 없으면(null) 평소 상태다.
 *
 * 2026-09-08 검수: 허용하면 인정 없이 다음 관문의 부정문이 같은 자리에 떴고, 거부하면
 * 아무 변화가 없었고, "다시 묻지 않음" 뒤에는 버튼이 다이얼로그 없이 즉시 거부를 돌려주는
 * 죽은 버튼이 됐다. 셋 다 "방금 시킨 대로 했는데 왜 이러지"다.
 */
sealed class GateFeedback {
    /** 방금 [gate] 를 넘겼다. 다음 관문 헤더 위에 "문자 검사를 켰어요." 한 줄. */
    data class JustPassed(val gate: ProtectionGate) : GateFeedback()

    /** 방금 [gate] 다이얼로그에서 거부했다. 본문 둘째 줄이 "방금 화면에서 '허용'을 눌러야 켜져요." */
    data class Denied(val gate: ProtectionGate) : GateFeedback()

    /** [gate] 가 영구 거부됐다. 버튼이 설정 화면으로 간다 — 눌러도 아무 일 없는 버튼을 두지 않는다. */
    data class NeedsSettings(val gate: ProtectionGate) : GateFeedback()
}

/**
 * 관문 하나가 막혀 있는 상태 = **보호가 실제로 꺼져 있다.**
 *
 * 셋 다 "권한 하나 빠짐"이 아니라 기능 정지다. 문자를 못 읽으면 검사할 것이 안 들어오고,
 * 알림이 막히면 찾아도 못 알리고, 기본 브라우저가 없으면 링크가 아예 우리에게 안 온다
 * (①.5 스파이크 — 인텐트 선택창 폴백도 없다). 그래서 홈에서 가장 큰 글자가 그 사실을 말한다.
 *
 * 이 화면은 앱에서 사용자가 **반드시 눌러야 하는 버튼이 있는 유일한 홈 상태**이고,
 * 관문이 여럿 막혀 있어도 버튼은 항상 하나다.
 *
 * 도형을 붙이지 않는다(2026-09-08). 처음엔 앰버 삼각형+"주의"를 달았는데, 목록 행의
 * "주의" 배지와 같은 표지가 두 가지 뜻(수상한 링크 / 앱 설정 필요)을 갖게 됐다 —
 * 고령 사용자가 노란 삼각형을 보고 수상한 문자를 찾아 목록을 훑는다. 도형 3개는 링크 판정 전용이다.
 * 표지판은 큰 제목과 전폭 버튼이 이미 한다.
 *
 * 본문은 두 줄: 첫 줄은 **왜 필요한가**, 둘째 줄은 **어떻게 켜나**(시스템 대화상자가 2탭이라는
 * 실측을 문장이 예고한다 — APP_WRITING ①). 요청은 버튼과 둘째 줄이 하므로 첫 줄은 요청하지 않는다.
 */
@Composable
fun ProtectionOffHeader(
    gate: ProtectionGate,
    guardianName: String?,
    feedback: GateFeedback?,
    onEnable: () -> Unit,
    /** 보호자 휴대폰(G1). 그 휴대폰은 문자를 검사하지 않는다 — 알림 관문의 이유가 "가족 휴대폰에 위험한 문자가 오면"이다. */
    forGuardian: Boolean = false,
) {
    val copy = gateCopy(gate, forGuardian)
    val needsSettings = feedback is GateFeedback.NeedsSettings && feedback.gate == gate
    val denied = feedback is GateFeedback.Denied && feedback.gate == gate
    val justPassed = (feedback as? GateFeedback.JustPassed)?.gate

    val body = when {
        needsSettings -> "${copy.settingsHow}\n아래 버튼을 누르면 설정 화면이 열려요."
        denied -> "${copy.why}\n${copy.deniedHow}"
        else -> "${copy.why}\n${copy.how}"
    }
    val button = if (needsSettings) "설정에서 허용하기" else copy.button

    // 여백은 감싸는 카드가 준다(홈의 첫 카드).
    Column {
        if (justPassed != null && justPassed != gate) {
            // 방금 시킨 대로 했다는 인정. 없으면 같은 자리에 다음 부정문이 떠서 "안 됐나?"가 된다.
            Prose(gateCopy(justPassed).passed, style = Type.Body18.copy(color = InkSecondary))
            Spacer(Modifier.height(Dim.gapTight))
        }
        Prose(copy.headline, style = Type.Title28.copy(color = Ink))
        Spacer(Modifier.height(Dim.gapTight))
        Prose(body, style = Type.Body18.copy(color = Ink))
        Spacer(Modifier.height(Dim.gapSection))
        PrimaryAction(button, onEnable)
        if (guardianName != null) {
            // 버튼과 다른 주제다 — gapTight(16)로 붙이면 버튼의 캡션처럼 읽힌다.
            Spacer(Modifier.height(Dim.gapBlock))
            GuardianLine(guardianName)
        }
    }
}

private data class GateCopy(
    val headline: String,
    val why: String,
    val how: String,
    val deniedHow: String,
    val settingsHow: String,
    val button: String,
    /** 이 관문을 넘긴 직후 다음 관문 헤더 위에 뜨는 인정 한 줄 */
    val passed: String,
)

/** 관문별 문구. 시스템 대화상자·설정 화면이 실제로 쓰는 낱말('허용', 'SMS', '알림')을 그대로 예고한다. */
private fun gateCopy(gate: ProtectionGate, forGuardian: Boolean = false): GateCopy =
    // 보호자 휴대폰은 알림 관문 하나뿐이다. 자녀 문구("위험한 문자를 찾으면")는 그 휴대폰이 검사하는 것처럼 읽혔다(2026-10-25).
    if (forGuardian && gate == ProtectionGate.NOTIFICATION) {
        gateCopy(gate).copy(
            headline = "가족 휴대폰 알림을 받을 수 없어요",
            why = "가족 휴대폰에 위험한 문자가 오면 바로 알려드리려면 알림이 필요해요.",
        )
    } else when (gate) {
        ProtectionGate.SMS -> GateCopy(
            headline = "아직 문자를 검사할 수 없어요",
            why = "받은 문자를 멈칫 서버에 보내 확인하려면 문자 읽기가 필요해요.",
            how = "아래 버튼을 누르고 '허용'을 눌러 주세요.",
            deniedHow = "방금 화면에서 '허용'을 눌러야 켜져요. 다시 한 번 눌러 주세요.",
            settingsHow = "설정 화면에서 'SMS'를 허용해 주세요.",
            button = "문자 검사 켜기",
            passed = "문자 검사를 켰어요.",
        )
        ProtectionGate.NOTIFICATION -> GateCopy(
            headline = "위험을 찾아도 알려드릴 수 없어요",
            // 2026-10-15 부터 링크 없는 위험 문자도 알린다 — "위험한 링크를"에서 바꿨다.
            why = "위험한 문자를 찾으면 바로 알려드리려면 알림이 필요해요.",
            how = "아래 버튼을 누르고 '허용'을 눌러 주세요.",
            deniedHow = "방금 화면에서 '허용'을 눌러야 켜져요. 다시 한 번 눌러 주세요.",
            settingsHow = "설정 화면에서 '알림'을 허용해 주세요.",
            button = "알림 켜기",
            passed = "알림을 켰어요.",
        )
        ProtectionGate.BROWSER -> GateCopy(
            headline = "아직 링크를 검사할 수 없어요",
            why = "링크를 열기 전에 멈칫이 먼저 확인하려면 멈칫을 기본 브라우저로 정해야 해요.",
            how = "아래 버튼을 누르고 '멈칫'을 고른 뒤 확인을 눌러 주세요.",
            deniedHow = "방금 화면에서 '멈칫'을 고르고 확인을 눌러야 켜져요. 다시 한 번 눌러 주세요.",
            settingsHow = "설정 화면에서 기본 브라우저를 '멈칫'으로 골라 주세요.",
            button = "기본 브라우저로 설정하기",
            passed = "기본 브라우저로 설정했어요.",
        )
    }

