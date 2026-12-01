package com.meomchit.analysis.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 서버와 공유하는 위험도 enum. 값은 API_CONTRACT 0절의 "위험도 공통 enum" 그대로다.
 * 문자열을 바꾸면 서버 응답이 파싱되지 않으므로 계약 문서를 먼저 고칠 것.
 */
@Serializable
enum class RiskLevel {
    @SerialName("SAFE") SAFE,
    @SerialName("WARNING") WARNING,
    @SerialName("DANGER") DANGER,
}

/**
 * 링크를 탭한 순간 트램폴린이 내리는 1차 판정.
 *
 * 이 판정은 **네트워크 없이 메모리에서 동기로** 나와야 한다. LinkGuardActivity 가
 * Theme.NoDisplay 라 onResume 완료 전에 finish() 해야 하고, 그래야 안전한 링크에서
 * 화면 깜빡임이 없다 (APP_UX_SPEC 5절 "🟢일 때 앱의 존재를 느끼면 안 된다").
 */
sealed interface LocalVerdict {
    /** 화이트리스트 히트 또는 미지의 도메인 — 그대로 브라우저로 넘긴다. */
    data object PassThrough : LocalVerdict

    /** 보호자가 차단한 링크 (S5 차단 화면). */
    data class Blocked(val reason: String, val blockedAtIso: String?, val byGuardian: String?) : LocalVerdict
}
