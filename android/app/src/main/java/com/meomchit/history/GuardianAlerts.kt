package com.meomchit.history

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.TypeConverters
import kotlinx.coroutines.flow.Flow

/**
 * 보호자 휴대폰이 받은 알림 한 건 — G1 목록·G2 상세의 원본.
 *
 * 서버 목록(`GET /v1/events`)을 그대로 그리지 않고 **로컬에 쌓는** 이유 둘:
 * 1. 실서버는 아직 `GET /v1/events` 가 405 다(API_CONTRACT 9절). 푸시로 받은 건을 저장해 두면
 *    목록이 비지 않는다. 서버가 붙으면 목록은 로컬 ∪ 서버가 된다.
 * 2. "괜찮아요"(CLOSED)·"차단했어요"(BLOCKED)를 서버에 기록할 엔드포인트가 계약에 없다.
 *    로컬 상태가 서버값을 이긴다 — 서버가 OPEN 을 다시 보내도 되살아나지 않는다.
 *
 * 표시 문자열은 저장하지 않는다(ScanEntity 와 같은 원칙). `sender`·`createdAt` 을 두고 문장은 화면이 만든다.
 */
@Entity(tableName = "guardian_alert")
data class GuardianAlertEntity(
    /** 서버 eventId. 푸시에 없으면 앱이 `local-<hash>` 를 만든다(같은 url+시각이면 같은 값 → 중복 방지). */
    @PrimaryKey val eventId: String,
    val childId: String,
    /** 계약 8-1: 이벤트의 url 은 **실제 도착지(finalUrl)** 다. 문자에 있던 주소가 아니다. */
    val url: String,
    val sender: String?,
    /** RiskLevel.name */
    val riskLevel: String,
    val createdAt: Long,
    /** 서버가 주면 그대로, 없으면 null — 앱이 지어내지 않는다. */
    val title: String?,
    val summary: String?,
    @TypeConverters(ReasonsConverter::class)
    val reasons: List<String> = emptyList(),
    val analysisId: String?,
    /** OPEN | BLOCKED | CLOSED — [AlertStatus]. 로컬이 진실이다. */
    val status: String = AlertStatus.OPEN,
    /** null = 문자, [ORIGIN_QR] = 자녀가 QR 코드를 찍었다(서버1 이벤트의 source). 화면이 "문자" 대신 "QR 코드"라고 쓴다. */
    val source: String? = null,
)

object AlertStatus {
    const val OPEN = "OPEN"
    const val BLOCKED = "BLOCKED"
    const val CLOSED = "CLOSED"
}

@Dao
interface GuardianAlertDao {

    @Query("SELECT * FROM guardian_alert ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<GuardianAlertEntity>>

    @Query("SELECT * FROM guardian_alert WHERE eventId = :id")
    suspend fun byId(id: String): GuardianAlertEntity?

    /** 새 건만 넣는다 — 이미 있는 건의 로컬 status 를 서버값으로 덮지 않는다. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(row: GuardianAlertEntity): Long

    @Query("UPDATE guardian_alert SET status = :status WHERE eventId = :id")
    suspend fun setStatus(id: String, status: String)
}
