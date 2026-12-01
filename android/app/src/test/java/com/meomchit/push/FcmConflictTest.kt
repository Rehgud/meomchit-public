package com.meomchit.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 서버1 `POST /v1/devices/fcm-token` 409 의 갈래(계약 C1). 토큰을 잘못 지우면 그 휴대폰은 알림을 못 받고,
 * 못 지우면 역할을 바꾼 휴대폰이 알림을 못 받는다 — 둘 다 조용히 틀리는 종류라 잠가 둔다.
 */
class FcmConflictTest {

    @Test fun `구조화된 409 본문`() {
        val body = """{"detail":{"code":"TOKEN_IN_USE","message":"다른 기기에 연결된 토큰은 등록할 수 없습니다."}}"""
        assertEquals("TOKEN_IN_USE" to "다른 기기에 연결된 토큰은 등록할 수 없습니다.", conflictOf(body))
    }

    @Test fun `옛 서버1 문자열 detail 은 코드 없음`() {
        assertEquals(null to "다른 기기에 연결된 토큰은 등록할 수 없습니다.", conflictOf("""{"detail":"다른 기기에 연결된 토큰은 등록할 수 없습니다."}"""))
    }

    @Test fun `본문이 없거나 깨졌으면 둘 다 없음`() {
        assertEquals(null to null, conflictOf(null))
        assertEquals(null to null, conflictOf(""))
        assertEquals(null to null, conflictOf("<html>502</html>"))
        assertEquals(null to null, conflictOf("""{"detail":[{"loc":["body"]}]}"""))
    }

    @Test fun `TOKEN_IN_USE 는 토큰을 바꾼다`() = assertTrue(rotateOnConflict("TOKEN_IN_USE", "resume"))

    @Test fun `ROLE_MISMATCH 는 바꿔도 같은 409 라 바꾸지 않는다`() =
        assertFalse(rotateOnConflict("ROLE_MISMATCH", "resume"))

    @Test fun `onNewToken 에서는 어떤 코드여도 바꾸지 않는다`() {
        assertFalse(rotateOnConflict("TOKEN_IN_USE", "onNewToken"))
        assertFalse(rotateOnConflict(null, "onNewToken"))
    }

    @Test fun `코드 없는 옛 서버1·모르는 코드는 원래대로 한 번 바꾼다`() {
        assertTrue(rotateOnConflict(null, "resume"))
        assertTrue(rotateOnConflict("DEVICE_CONFLICT", "retry1"))
    }
}
