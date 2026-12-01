package com.meomchit.history

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 검사 이력 한 건. 홈(S2) "최근 검사" 목록의 원본이다.
 *
 * **표시용 문자열을 저장하지 않는다.** `"오후 11:05 · 차단됨"` 같은 값을 넣고 싶어지지만,
 * 그러면 24시간제로 바꾸거나 문구를 고칠 때 이미 저장된 행이 옛날 문구로 남는다.
 * 시각은 epoch millis 로, 상태는 열거값으로 넣고 **문장은 화면에서 만든다.**
 *
 * ①단계의 하드코딩 `SampleRecords` 를 이 테이블이 대체한다
 * (HomeScreen.ScanRecord 주석 "③단계에서 Room 으로 교체된다").
 */
@Entity(tableName = "scan_history")
data class ScanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,

    /** 문자를 받은 시각(epoch millis). 정렬·"오늘" 집계의 기준. */
    val receivedAt: Long,

    val sender: String?,
    /** 문자 원문. 홈 제목과 상세 화면이 여기서 만들어진다. */
    val smsBody: String,

    val url: String,
    val host: String?,

    /**
     * 리디렉션 체인. 서버가 실제로 따라간 경로다(API_CONTRACT 1-2).
     * S4 상세에만 나온다 — 경고 화면(S3)에 주소를 늘어놓으면 고령 사용자에게
     * 판단 근거가 아니라 소음이다(APP_UX_SPEC 4절).
     */
    @TypeConverters(ReasonsConverter::class)
    val redirectChain: List<String> = emptyList(),

    /** 리디렉션을 다 따라간 뒤의 최종 주소. `url` 과 다르면 그 자체가 신호다. */
    val finalUrl: String? = null,

    /** [com.meomchit.analysis.model.RiskLevel] 의 name. enum 을 그대로 넣지 않는 이유는 마이그레이션 때문. */
    val riskLevel: String,
    val title: String,
    val summary: String,
    /**
     * 근거 문장들. **자르지 않고 전부 저장한다** — S3 는 3줄까지만 보여주고
     * 나머지는 S4 에서 본다(APP_UX_SPEC 4절 "3줄을 넘으면 자르지 말고 상위 3개만").
     * 표시에서 자르는 것과 저장에서 자르는 것은 다르다.
     *
     * **JSON 배열로 저장한다.**
     *
     * 줄바꿈이나 `|` 로 이어 붙이고 싶어지지만 안 된다 — 이 문장들은 서버가 쓴 한국어라
     * 어떤 문자든 들어올 수 있고(METADATA_SCOPE 3절, 앱은 그대로 출력한다),
     * 구분자가 문장 안에 한 번이라도 들어오면 근거가 조용히 쪼개진다.
     */
    @TypeConverters(ReasonsConverter::class)
    val reasons: List<String>,

    /** [com.meomchit.analysis.ScanSource] 의 name. "무엇이 이 판정을 내렸나". */
    val decidedBy: String,

    /**
     * 서버 판정을 실제로 받았는가.
     * false 면 이 행은 **이 휴대폰에서만 본 결과**다 — 화면이 그렇게 말해야 한다
     * (APP_UX_SPEC 5절 "자세한 확인은 나중에").
     */
    @ColumnInfo(defaultValue = "0") val serverConfirmed: Boolean,

    val score: Double?,
    val analysisId: String?,

    /**
     * 이 링크가 어디서 왔나. null = 문자, [ORIGIN_QR] = QR 코드(앱 안 스캐너·카메라 앱). 계약의 `context.source` 와 같은 값이다.
     * QR 행은 홈의 문자 통계("오늘 검사한 문자"·"위험 발견")와 재검사에서 뺀다 — 문자가 아니고, 보호자에게 보고하지 않는다
     * ([com.meomchit.analysis.ScanPipeline.checkLink]). 목록과 링크 탭 조회에는 들어간다.
     */
    val origin: String? = null,
)

const val ORIGIN_QR = "QR"

/**
 * 확인이 끝나지 않은 판정 — 홈이 "모두 안전해요"라고 말하면 안 되고, 재검사가 다시 물어야 하는 것.
 * [com.meomchit.analysis.ScanSource] 의 ON_DEVICE(서버에 못 닿음)·SERVER_PENDING(분석 보류). 두 쿼리가 같이 쓴다.
 */
private const val UNCONFIRMED = "('ON_DEVICE', 'SERVER_PENDING')"

@Dao
interface ScanDao {

    @Insert
    suspend fun insert(row: ScanEntity): Long

    @Query("SELECT * FROM scan_history ORDER BY receivedAt DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<ScanEntity>>

    @Query("SELECT * FROM scan_history WHERE id = :id")
    suspend fun byId(id: Long): ScanEntity?

    /** 오늘 검사한 **문자** 수. QR 코드(origin)는 세지 않는다 — 홈이 "검사한 문자"·"위험한 문자가 왔어요"라고 말한다. */
    @Query("SELECT COUNT(*) FROM scan_history WHERE receivedAt >= :since AND origin IS NULL")
    fun countSince(since: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM scan_history WHERE receivedAt >= :since AND riskLevel = 'DANGER' AND origin IS NULL")
    fun countDangerSince(since: Long): Flow<Int>

    /** 오늘 🟡 문자 수. 1통이라도 있으면 홈이 "모두 안전해요"·"나머지 문자는 안전했어요"라고 말하지 않는다. */
    @Query("SELECT COUNT(*) FROM scan_history WHERE receivedAt >= :since AND riskLevel = 'WARNING' AND origin IS NULL")
    fun countCautionSince(since: Long): Flow<Int>

    /**
     * 오늘 중 **확인이 끝나지 않은**(서버에 못 닿음·분석 보류) 건수. 홈이 "모두 안전해요"라고 말해도 되는지를 가른다.
     *
     * `serverUnavailable`(가장 최근 건이 온디바이스인가)로는 부족하다 — 아침에 서버가
     * 끊겼다가 지금은 붙었으면 최근 건은 서버 판정이지만 오늘 중 몇 건은 확인이 안 된 채다.
     * 그 상태에서 "오늘 온 문자의 링크를 **전부** 확인했어요"는 거짓말이 된다.
     */
    @Query("SELECT COUNT(*) FROM scan_history WHERE receivedAt >= :since AND decidedBy IN $UNCONFIRMED AND origin IS NULL")
    fun countUncheckedSince(since: Long): Flow<Int>

    /**
     * 링크 탭 시점 조회(④(b)) — 이 호스트로 온 가장 최근 판정 한 행.
     * `host` 는 [com.meomchit.analysis.OnDeviceHeuristic.hostOf] 로 정규화된 값이고, 조회하는 쪽도 같은 함수를 쓴다.
     *
     * 확인이 끝나지 않은 🟢 은 건너뛴다. 서버에 못 닿았을 때의 🟢 은 "못 찾았다"이지 판정이 아니다 — 그 행이
     * 가장 최근이라고 탭을 통과시키면, 같은 호스트로 앞서 서버가 내린 🔴·🟡 이 서버가 한 번 답을 못 한 것만으로 풀린다.
     * 확인 안 된 🟡·🔴 은 그대로 쓴다(경고는 확인 전이라도 경고다).
     */
    @Query(
        "SELECT * FROM scan_history WHERE host = :host AND receivedAt >= :since " +
            "AND NOT (riskLevel = 'SAFE' AND decidedBy IN $UNCONFIRMED) ORDER BY receivedAt DESC LIMIT 1"
    )
    suspend fun latestByHost(host: String, since: Long): ScanEntity?

    /**
     * 확인이 끝나지 않은 행들(서버에 못 닿음·분석 보류) — 재검사 대상. 최근 것부터.
     * QR 코드는 다시 묻지 않는다: 사용자가 결과를 보고 이미 열지 말지 정했고, 재검사의 알림·보고는 "문자"라고 말한다.
     */
    @Query("SELECT * FROM scan_history WHERE receivedAt >= :since AND decidedBy IN $UNCONFIRMED AND origin IS NULL ORDER BY receivedAt DESC")
    suspend fun uncheckedSince(since: Long): List<ScanEntity>

    /**
     * 서버 응답이 늦게 도착했을 때 같은 행을 갱신한다.
     * ④(b)의 재검사([com.meomchit.analysis.ScanPipeline.recheckUnconfirmed])가 쓴다 — 서버가 잠깐 끊겼던 문자를
     * 앱을 열 때 다시 물어 "이 휴대폰에서만 확인"을 서버 판정으로 바꾼다.
     */
    @Query(
        "UPDATE scan_history SET riskLevel = :riskLevel, title = :title, summary = :summary, " +
            "reasons = :reasons, decidedBy = :decidedBy, serverConfirmed = :serverConfirmed, score = :score, " +
            "analysisId = :analysisId, redirectChain = :redirectChain, finalUrl = :finalUrl WHERE id = :id"
    )
    suspend fun applyServerResult(
        id: Long,
        riskLevel: String,
        title: String,
        summary: String,
        reasons: List<String>,
        decidedBy: String,
        /** 재검사가 또 "분석 보류"를 받으면 false 로 남는다 — 1 로 박아 두면 확인 안 된 행이 확인된 것처럼 보인다. */
        serverConfirmed: Boolean,
        score: Double?,
        analysisId: String?,
        redirectChain: List<String>,
        finalUrl: String?,
    )
}

object ReasonsConverter {
    private val serializer = ListSerializer(String.serializer())

    @TypeConverter
    fun fromList(value: List<String>): String = Json.encodeToString(serializer, value)

    @TypeConverter
    fun toList(value: String): List<String> =
        runCatching { Json.decodeFromString(serializer, value) }.getOrDefault(emptyList())
}

/**
 * `exportSchema = false` 인 이유: `ksp { arg("room.schemaLocation", ...) }` 는 Gradle
 * 태스크 출력으로 등록되지 않아서, 이 프로젝트처럼 `org.gradle.caching=true` 인 상태에서
 * `kspDebugKotlin` 이 캐시로 맞으면 **스키마 JSON 이 아예 안 나온다.** 있다고 믿는 파일이
 * 없는 상태가 제일 나쁘다. P0 에서는 마이그레이션을 쓰지 않으므로(아래 참조) 끈다.
 * 사용자 데이터가 생기는 P1 에서 androidx.room Gradle 플러그인 + `room { schemaDirectory(...) }`
 * 로 제대로 켠다 — 그게 이 캐시 문제를 없애려고 Room 2.6.0 에 들어온 물건이다.
 */
@Database(entities = [ScanEntity::class, GuardianAlertEntity::class], version = 4, exportSchema = false)
@TypeConverters(ReasonsConverter::class)
abstract class MeomchitDatabase : RoomDatabase() {
    abstract fun scanDao(): ScanDao
    /** ⑤ 보호자 휴대폰의 알림 저장소. */
    abstract fun guardianAlertDao(): GuardianAlertDao
}

/**
 * 3 → 4: QR 코드 확인(2026-10-25 — 자녀 [ScanEntity.origin], 보호자 [GuardianAlertEntity.source]). 열만 붙인다 — 지우고 다시
 * 만들면 시연 휴대폰의 검사 이력과 보호자 알림 목록이 업데이트 한 번에 사라진다. 기존 행은 전부 문자라 null 그대로 맞다.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE scan_history ADD COLUMN origin TEXT")
        db.execSQL("ALTER TABLE guardian_alert ADD COLUMN source TEXT")
    }
}
