package com.meomchit.push

import com.meomchit.analysis.model.RiskLevel
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 서버1 → 앱 푸시(API_CONTRACT 5절). **값이 전부 문자열**이다 — FCM data 메시지는 `Map<String,String>` 이고,
 * 그래서 계약도 `"blockedDomains":"[...]"`, `"strictMode":"true"` 로 적혀 있다. 여기서만 타입으로 바꾼다.
 *
 * 입력을 정확히 `Map<String,String>` 으로 두면 adb(`DevPushReceiver`)·개발용 띠·⑧의
 * `FirebaseMessagingService.onMessageReceived(m.data)` 가 같은 모양을 준다.
 */
sealed class PushMessage {

    /** 보호자에게 — 자녀 휴대폰에서 위험 링크가 감지됐다. [url] 이 빈 문자열이면 링크 없는 위험 문자(MESSAGE_SMISHING)다. */
    data class DangerDetected(
        val childId: String,
        val url: String,
        val riskLevel: RiskLevel,
        val eventId: String?,
        val sender: String?,
        val title: String?,
        val summary: String?,
        val reasons: List<String>,
        val analysisId: String?,
        /** null = 문자, "QR" = 자녀가 QR 코드를 찍었다(계약 5절, 2026-10-25). */
        val source: String? = null,
    ) : PushMessage()

    /** 자녀에게 — 보호자가 정책을 바꿨다. 목록을 통째로 싣고 온다. */
    data class PolicyUpdate(
        val blockedDomains: List<String>,
        val blockedSenders: List<String>,
        val strictMode: Boolean,
    ) : PushMessage()

    data class Unknown(val type: String?) : PushMessage()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val listOfString = ListSerializer(String.serializer())

        fun parse(data: Map<String, String>): PushMessage = when (data["type"]) {
            // MESSAGE_SMISHING = 링크 없는 위험 문자(서버1 notifications.py). url 이 없으니 "" 로 둔다 — 화면은 빈 url 을 "링크 없는 문자"로 읽는다.
            "DANGER_DETECTED", "MESSAGE_SMISHING" -> {
                val url = data["url"].orEmpty()
                val childId = data["childId"]
                if ((url.isBlank() && data["type"] == "DANGER_DETECTED") || childId.isNullOrBlank()) Unknown("${data["type"]}(필수값 없음)")
                else DangerDetected(
                    childId = childId,
                    url = url,
                    riskLevel = runCatching { RiskLevel.valueOf(data["riskLevel"].orEmpty()) }.getOrDefault(RiskLevel.DANGER),
                    eventId = data["eventId"]?.takeIf { it.isNotBlank() },
                    sender = data["sender"]?.takeIf { it.isNotBlank() },
                    title = data["title"]?.takeIf { it.isNotBlank() },
                    summary = data["summaryMessage"]?.takeIf { it.isNotBlank() } ?: data["summary"]?.takeIf { it.isNotBlank() },
                    reasons = stringList(data["detailReasons"]),
                    analysisId = data["analysisId"]?.takeIf { it.isNotBlank() },
                    source = data["source"]?.takeIf { it.isNotBlank() },
                )
            }
            "POLICY_UPDATE" -> PolicyUpdate(
                blockedDomains = stringList(data["blockedDomains"]),
                blockedSenders = stringList(data["blockedSenders"]),
                strictMode = data["strictMode"]?.trim()?.equals("true", ignoreCase = true) == true,
            )
            else -> Unknown(data["type"])
        }

        /** `["a","b"]` JSON 배열 문자열. 실패하면 콤마 분리 폴백 — adb 로 손으로 칠 때 따옴표가 벗겨진다(조사 실측). */
        private fun stringList(raw: String?): List<String> {
            val s = raw?.trim().orEmpty()
            if (s.isEmpty()) return emptyList()
            runCatching { json.decodeFromString(listOfString, s) }.getOrNull()?.let { return it }
            return s.removePrefix("[").removeSuffix("]").split(',')
                .map { it.trim().trim('"', '\'') }
                .filter { it.isNotEmpty() }
        }
    }
}
