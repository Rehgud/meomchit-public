package com.meomchit.network.api

import com.meomchit.network.dto.*
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * 서버 2 — Analysis Backend (노가언). 개발 Base URL `:8001`.
 *
 * 인터페이스는 하나고 구현만 Fake ↔ Retrofit 으로 갈린다.
 * 그래서 ⑧ 통합이 "호출부 다시 짜기"가 아니라 **플래그 뒤집기**가 된다.
 */
interface AnalysisApi {

    /** 1-1. 온디바이스 1차가 부르는 빠른 조회. GSB 키를 앱에 두지 않으려고 서버를 경유한다. */
    @POST("v1/gsb-check")
    suspend fun gsbCheck(@Body body: GsbCheckRequest): GsbCheckResponse

    /** 1-2. 2차 정밀 분석. 응답 구조가 곧 신호등 화면(S3)의 데이터 모델이다. */
    @POST("v1/analyze")
    suspend fun analyze(@Body body: AnalyzeRequest): AnalyzeResponse
}

/**
 * 서버 1 — Core Backend (이미르). 개발 Base URL `:8000`.
 * 기기등록·페어링·정책·이벤트·원격차단, 그리고 FCM 서버 발송.
 */
interface CoreApi {

    /** 2-1 */
    @POST("v1/devices/fcm-token")
    suspend fun registerFcmToken(@Body body: FcmTokenRequest): OkResponse

    /** 3-1. 자녀 앱이 로컬 캐시(PolicyCache·Room)로 동기화한다. */
    @GET("v1/policy/{childId}")
    suspend fun getPolicy(@Path("childId") childId: String): PolicyResponse

    /**
     * 4-1. 위험 이벤트 보고.
     *
     * 기본 호출자는 **서버 2**다(분석 직후 outbox, API_CONTRACT 8-1).
     * 앱은 서버 2가 보고를 맡지 않은 판정만 보낸다 — `eventDelivery` 가 QUEUED 가 아닌 서버 판정,
     * 온디바이스·GSB·로컬 차단, 재검사로 🟢 에서 올라간 건(P0-3, ScanPipeline).
     * 어느 경우든 그 링크의 analyze 에 실었던 `analysisId` 를 그대로 실어 서버 1의 멱등 처리에 맡긴다 — 앱이 포기한 analyze 를
     * 서버 2가 늦게 보고해도 한 건이다(계약 C4).
     * 서버2 SQLite outbox 가 서버1 전송 실패를 복구한다. 서버1은 서버2의 서버 전용 키와 앱 폴백의 앱 키를 구분해서 검증한다.
     */
    @POST("v1/events")
    suspend fun reportEvent(@Body body: EventRequest): EventResponse

    /** 4-2. 보호자 앱(G1·G3)의 이벤트 목록. */
    @GET("v1/events")
    suspend fun listEvents(
        @Query("childId") childId: String,
        @Query("limit") limit: Int = 20,
    ): EventListResponse

    /** 4-3. 보호자 원격 차단 → 서버 1이 정책 DB 갱신 후 자녀 기기로 POLICY_UPDATE 푸시. */
    @POST("v1/guardian/block")
    suspend fun guardianBlock(@Body body: BlockRequest): OkResponse
}
