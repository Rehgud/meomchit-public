package com.meomchit.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/** 홈 헤드라인 갈래. 🟡 을 세지 않던 때는 목록에 "주의"가 있는 날에도 홈이 "모두 안전해요"라고 했다(2026-10-25). */
class HomeStatusTest {

    @Test fun `주의가 있는 날은 모두 안전이 아니다`() =
        assertEquals(HomeStatus.CAUTION, homeStatusOf(dangerToday = 0, cautionToday = 1, scannedToday = 3, allChecked = true))

    @Test fun `위험이 주의보다 먼저다`() =
        assertEquals(HomeStatus.DANGER, homeStatusOf(dangerToday = 1, cautionToday = 2, scannedToday = 3, allChecked = true))

    @Test fun `전부 확인된 안전만 초록이다`() {
        assertEquals(HomeStatus.SAFE, homeStatusOf(0, 0, scannedToday = 3, allChecked = true))
        assertEquals(HomeStatus.NEUTRAL, homeStatusOf(0, 0, scannedToday = 3, allChecked = false))
        assertEquals(HomeStatus.NEUTRAL, homeStatusOf(0, 0, scannedToday = 0, allChecked = true))
    }
}
