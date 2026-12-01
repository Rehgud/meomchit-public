package com.meomchit.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.meomchit.ui.component.PrimaryAction
import com.meomchit.ui.component.Prose
import com.meomchit.ui.component.SecondaryAction
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.compactHeight
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Type
import com.meomchit.ui.component.CardGap
import com.meomchit.ui.component.SectionCard
import com.meomchit.ui.theme.Canvas

/**
 * S1 — 역할 선택. 첫 실행, 역할이 저장돼 있지 않을 때 홈 대신 뜬다. 관문(문자·알림·브라우저)보다 앞이다.
 *
 * "자녀/보호자/모드"를 쓰지 않는다(APP_UX_SPEC 3절 — 본인이 "자녀"로 불리는 건 어색하다).
 * 두 답은 **이 휴대폰이 어느 쪽인가**로 갈리므로 "이 휴대폰 / 가족 휴대폰"이 축이다.
 *
 * 두 버튼이 대등한데 하나만 기본 버튼인 이유 — 실수의 비용이 비대칭이라서다. 고령 사용자가 잘못
 * "지켜보기"를 고르면 **보호가 조용히 꺼진 채** 앱은 멀쩡해 보인다(무성 실패). 보호자가 잘못 "지키기"를
 * 고르면 문자 읽기 관문이 떠서 바로 알아챈다. 안전한 쪽이 크다(DESIGN 4절).
 *
 * 설명 문장을 버튼 **위**에 둔다 — 관문 헤더와 같은 골격(왜 → 버튼). 버튼을 누르면 무슨 일이 나는지
 * 문장이 먼저 말한다(APP_WRITING ①). "나중에 바꿀 수 있어요"는 쓰지 않는다 — P0 는 재설치라 거짓이다.
 */
@Composable
fun RoleScreen(onChild: () -> Unit, onGuardian: () -> Unit) {
    // 낮은 화면(커버 가로 등)에서 두 번째 선택지가 첫 화면 밖으로 밀리지 않게 구역 간격을 좁힌다.
    val gap = if (compactHeight) Dim.gapTight else Dim.gapSection
    Column(
        Modifier
            .fillMaxSize()
            .background(Canvas)
            .windowInsetsPadding(WindowInsets.systemBars)
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(if (compactHeight) Dim.gapBlock else Dim.screenTop))
        BasicText("멈칫", Modifier.padding(horizontal = Dim.gutter), style = Type.Wordmark18.copy(color = InkSecondary))
        Spacer(Modifier.height(gap))

        Prose("이 휴대폰에서 무엇을 할까요?", Modifier.padding(horizontal = Dim.gutter), style = Type.Title28.copy(color = Ink))
        Spacer(Modifier.height(gap))

        // 답 하나 = 카드 하나. 두 답이 한 덩어리로 읽히지 않게 하던 간격 규칙(묶음 안 16 < 묶음 사이 32)을 카드 경계가 대신한다.
        SectionCard {
            Prose("받은 문자를 멈칫 서버에서 검사하고, 위험하면 알려드려요.", style = Type.Body18.copy(color = Ink))
            Spacer(Modifier.height(Dim.gapTight))
            PrimaryAction("이 휴대폰 지키기", onChild)
        }
        CardGap()
        SectionCard {
            Prose("가족 휴대폰에 위험한 문자가 오면 이 휴대폰으로 알려드려요.", style = Type.Body18.copy(color = Ink))
            Spacer(Modifier.height(Dim.gapTight))
            SecondaryAction("가족 휴대폰 지켜보기", onGuardian)
        }

        Spacer(Modifier.height(Dim.screenBottom))
    }
}
