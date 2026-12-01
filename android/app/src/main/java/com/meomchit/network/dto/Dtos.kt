package com.meomchit.network.dto

import com.meomchit.analysis.model.RiskLevel
import kotlinx.serialization.Serializable

// docs/API_CONTRACT.md v0.2 와 1:1 대응. **계약을 바꾸려면 그 문서를 먼저 고친다.**
//
// 서버 구현(server/app/schemas.py)과 대조해서 맞췄고, 아직 구현이 없는 엔드포인트는
// 계약 문서를 따랐다. 서버가 아직 안 보내는 필드는 **전부 nullable + 기본값**으로 둔다 —
// 그래야 미르·가언이 필드를 채워 넣는 동안에도 앱이 파싱에 실패하지 않는다.

// ── 공통 ────────────────────────────────────────────────────
@Serializable
data class OkResponse(val ok: Boolean = true)

// ── 1. 분석 (서버 2) ─────────────────────────────────────────
@Serializable
data class GsbCheckRequest(val url: String)

@Serializable
data class GsbCheckResponse(
    val safe: Boolean,
    val riskLevel: RiskLevel,
    val source: String? = null,
    val reason: String? = null,
    /** `GSB_LISTED` | `NOT_PUBLIC_URL` | `NOT_LISTED`. 앱은 `reason` 문장이 아니라 이 값으로 근거 줄을 고른다. 옛 서버2는 안 보낸다. */
    val code: String? = null,
)

@Serializable
data class AnalyzeContext(
    val smsBody: String? = null,
    val sender: String? = null,
    /** "SMS" | "QR" | "MESSENGER" | "MANUAL" */
    val source: String? = null,
)

@Serializable
data class AnalyzeRequest(
    /** null 이면 본문(`context.smsBody`)만으로 판정한다. 빈 문자열은 422 다 — null 로 보낸다(explicitNulls=false 라 키가 빠진다). */
    val url: String? = null,
    val context: AnalyzeContext? = null,
    val childId: String? = null,
    /**
     * 앱이 문자 속 링크 하나마다 만든 UUID. 서버2는 이 값을 그대로 판정·outbox·이벤트 멱등키로 쓴다.
     * 앱의 폴백 보고(timeout·온디바이스·GSB·재검사)도 같은 값을 실어서, 늦게 도착한 서버2 보고와 서버1에서 한 건으로 합쳐진다.
     */
    val analysisId: String? = null,
)

/** 이 구조가 그대로 신호등 UI(S3)의 데이터 모델이다. 앱에서 새로 만드는 필드가 없다. */
@Serializable
data class AnalyzeResponse(
    val riskLevel: RiskLevel,
    val score: Double,
    val title: String,
    val summaryMessage: String,
    val detailReasons: List<String> = emptyList(),
    val redirectChain: List<String> = emptyList(),
    val finalUrl: String? = null,
    val analysisId: String? = null,
    /** 서버2가 이 판정의 이벤트를 서버1로 보낼 대기열에 넣었는지. `QUEUED` 면 앱은 보고하지 않는다(계약 8-1). */
    val eventDelivery: String? = null,
    /** 격리 분석 환경이 없어 "분석 보류" 🟡을 줬다 — 서버 판정이지만 확인이 끝난 게 아니다. 앱은 재검사 대상으로 둔다. */
    val analysisPending: Boolean = false,
)

// ── 2. 기기 등록 (서버 1) ────────────────────────────
@Serializable
data class FcmTokenRequest(
    val userId: String,
    /** "child" | "guardian" */
    val role: String,
    val fcmToken: String,
    val platform: String = "Android",
)

// ── 3. 정책 (서버 1) ──────────────────────────
@Serializable
data class PolicyResponse(
    val childId: String,
    val blockedDomains: List<String> = emptyList(),
    val blockedSenders: List<String> = emptyList(),
    val whitelistDomains: List<String> = emptyList(),
    /** 보호자가 켜면 🟡(WARNING)도 푸시한다 (APP_UX_SPEC 2절). */
    val strictMode: Boolean = false,
    val alwaysCheckServer: Boolean = false,
    val updatedAt: String? = null,
)

// ── 4. 이벤트 & 보호자 원격 대응 (서버 1) ────────────────────
@Serializable
data class EventRequest(
    val childId: String,
    /** MESSAGE_SMISHING 이면 null 이어야 한다(넣으면 422). */
    val url: String?,
    val sender: String? = null,
    val riskLevel: RiskLevel,
    /** 멱등키. 서버 1은 해석하지 않고 저장만 한다 (API_CONTRACT 8-1).
     *  앱이 폴백으로 보고할 때는 그 링크의 analyze 에 실었던 UUID 를 그대로 쓴다([AnalyzeRequest.analysisId]). */
    val analysisId: String? = null,
    // 판정 문장·근거는 싣지 않는다 — 서버1이 저장하지 않고 버린다(계약 10절 제안이 채택되지 않았다, 2026-10-25 정리).
    // url 이 이미 최종 도착지(finalUrl ?: url)라 finalUrl 도 따로 싣지 않는다.
    /** null = 서버 기본값 URL_RISK. 링크 없는 문자는 "MESSAGE_SMISHING"(계약 4-1). */
    val eventType: String? = null,
    /** null = 문자. "QR" = QR 코드 속 링크(계약 4-1, 2026-10-25) — 보호자 알림이 "문자가 왔어요"라고 하지 않게 한다. */
    val source: String? = null,
)

@Serializable
data class EventResponse(
    val ok: Boolean = true,
    val notifiedGuardians: Int = 0,
    /** 서버1은 항상 준다(schemas.py EventResponse 필수). mock·옛 서버와 호환하려고 nullable 로 둔다. */
    val eventId: String? = null,
    /** PENDING/SENDING일 때 알림 수는 진행 중 스냅샷이다. 최종 결과는 이벤트 조회로 확인한다. */
    val fcmStatus: String? = null,
)

@Serializable
data class EventItem(
    val eventId: String,
    val childId: String? = null,
    val url: String? = null,
    val sender: String? = null,
    val riskLevel: RiskLevel? = null,
    val createdAt: String? = null,
    /** "OPEN" | "BLOCKED" | "CLOSED" (제안 — 계약 예시는 OPEN 뿐) */
    val status: String? = null,
    // ── 계약 4-2 에 없는 optional 제안 필드(API_CONTRACT 10절). 서버가 안 보내면 null.
    val title: String? = null,
    val summaryMessage: String? = null,
    val detailReasons: List<String> = emptyList(),
    val analysisId: String? = null,
    /** null = 문자, "QR" = QR 코드(계약 4-2). */
    val source: String? = null,
)

@Serializable
data class EventListResponse(val events: List<EventItem> = emptyList())

@Serializable
data class BlockRequest(
    val guardianId: String,
    val childId: String,
    val domain: String? = null,
    val sender: String? = null,
    /** "BLOCK_DOMAIN" | "BLOCK_SENDER" */
    val action: String = "BLOCK_DOMAIN",
)
