package com.meomchit

import android.content.Context
import androidx.room.Room
import com.meomchit.analysis.ScanPipeline
import com.meomchit.guardian.GuardianAlertRepository
import com.meomchit.history.GuardianAlertDao
import com.meomchit.history.MeomchitDatabase
import com.meomchit.history.ScanDao
import com.meomchit.network.NetworkModule
import com.meomchit.notify.GuardianNotifier
import com.meomchit.notify.ScanNotifier
import com.meomchit.policy.AppRole
import com.meomchit.policy.PolicyCache
import com.meomchit.policy.PolicyRepository
import com.meomchit.policy.PolicyStore
import com.meomchit.push.PushInbox
import com.meomchit.sms.MmsInbox
import com.meomchit.sms.MmsWatchJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 수동 DI. Hilt 를 쓰지 않는 이유: 싱글턴이 몇 개뿐이라 이 파일로 충분하고,
 * KSP 프로세서를 하나 더 붙이면 Android Studio 없이 도는 build→install→screencap 루프가
 * 매 회 느려진다. 의존성이 늘어 관리하기 어려워지면 그때 Hilt 로 옮긴다.
 */
object ServiceLocator {

    /** MVP 는 기기 UUID 대신 데모용 고정값 (API_CONTRACT 0절 ID 규칙). ⑦단계에서 실제 페어링으로 교체.
     *  자녀 모드에서는 "나", 보호자 모드에서는 "지켜보는 휴대폰"이다. */
    const val DEMO_CHILD_ID = "device-uuid-1234"

    /** 보호자 모드의 "나". 계약 예시 값. ⑦ 페어링에서 실제 값으로. */
    const val DEMO_GUARDIAN_ID = "guardian-uuid-9"

    /**
     * 지켜보는 휴대폰 주인의 이름. 계약 어디에도 이름이 없어(⑤ 조사) ⑦ 전까지 상수다.
     * 실명처럼 보이는 "김영자"였는데, 시연을 보는 사람이 실제 인물로 헷갈릴 수 있어 역할 이름으로 바꿨다(2026-10-25 팀장).
     */
    const val DEMO_CHILD_NAME = "피보호자1"

    /** 자녀 휴대폰이 보여주는 보호자 이름("보호자1 님과 연결되어 있어요"). 서버 정책에는 이름이 없어 이것도 상수다. 전에는 "김보호". */
    const val DEMO_GUARDIAN_NAME = "보호자1"

    lateinit var policyCache: PolicyCache
        private set

    lateinit var policyRepository: PolicyRepository
        private set

    private lateinit var appContext: Context

    /**
     * `by lazy` 라 실제 DB 파일은 첫 쿼리 때 열린다 — 빌더를 Application.onCreate 에서
     * 만들어도 메인스레드 디스크 접근이 아니다. 대신 [init] 안에서 어떤 쿼리도 하지 않는다.
     */
    val database: MeomchitDatabase by lazy {
        Room.databaseBuilder(appContext, MeomchitDatabase::class.java, "meomchit.db")
            // 3 → 4(QR 코드)는 열 하나라 이력을 지키며 옮긴다 — 시연 휴대폰이 이미 이력을 갖고 있다.
            .addMigrations(com.meomchit.history.MIGRATION_3_4)
            // 그 밖의 경로(옛 버전에서 바로 올 때)는 이력을 버리고 다시 만든다. 검사 이력은 재현 가능한
            // 데이터이고(문자를 다시 넣으면 된다), 마이그레이션을 쓰다 시연 전날 앱이
            // 안 열리는 쪽이 훨씬 비싸다. 사용자 데이터가 생기는 P1 에서 마이그레이션을 붙인다.
            .fallbackToDestructiveMigration()
            .build()
    }

    lateinit var notifier: ScanNotifier
        private set

    lateinit var scanPipeline: ScanPipeline
        private set

    /** 장문 문자(LMS)·MMS 의 입구. 도착 알림 리시버·보관함 감시 작업·홈(화면에 돌아올 때)이 같이 부른다. */
    lateinit var mmsInbox: MmsInbox
        private set

    val scanDao: ScanDao get() = database.scanDao()
    val guardianAlertDao: GuardianAlertDao get() = database.guardianAlertDao()

    lateinit var guardianNotifier: GuardianNotifier
        private set

    lateinit var guardianAlerts: GuardianAlertRepository
        private set

    /** 푸시 수신 진입점 하나. adb 리시버·개발용 띠·(⑧) FCM 서비스가 전부 여기로 온다. */
    lateinit var pushInbox: PushInbox
        private set

    /**
     * 문자 처리 전용 스코프.
     *
     * `SmsReceiver` 는 액티비티도 뷰모델도 아니라 붙일 생명주기가 없다. 프로세스가 사는 동안
     * 사는 스코프가 필요하고, [SupervisorJob] 이라 한 통의 처리가 실패해도 다음 문자가
     * 취소되지 않는다. 리시버는 `goAsync()` 로 프로세스 우선순위를 붙잡고 있고
     * 작업마다 자체 시간 예산이 있으므로 이 스코프가 무한히 자라지 않는다.
     */
    val scanScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 프로세스당 한 번. 멱등이다 — 리시버가 살아 있는 프로세스로 들어올 때 다시 불려도
     * 정책 동기화를 두 번 치지 않는다.
     */
    fun init(context: Context) {
        if (::policyCache.isInitialized) return
        appContext = context.applicationContext
        policyCache = PolicyCache()

        // 서버 응답이 오기 전에도 링크 탭이 들어올 수 있다(앱이 죽어 있어도 트램폴린은 뜬다).
        // 그래서 시연 시나리오의 차단 도메인을 씨앗값으로 깔아두고, 동기화되면 덮어쓴다.
        policyCache.replace(
            blocked = setOf("kbstarr-security.tk", "fakebank-login.com"),
            whitelist = setOf("naver.com", "kbstar.com", "daum.net", "google.com"),
            blockedAt = "2026-09-02T05:11:00Z",
            guardian = DEMO_GUARDIAN_NAME,
        )
        // ⑥ 영속 — 마지막으로 저장된 정책이 씨앗값을 덮고, 그 뒤부터 캐시가 바뀔 때마다 저장된다.
        // 서버가 끊긴 채 앱이 재시작돼도 보호자의 차단이 남는다.
        val store = PolicyStore(appContext)
        store.load()?.let { p ->
            // 이름은 서버가 주지 않는다 — 저장된 값은 예전 씨앗값("김보호")일 수 있으니 늘 상수를 쓴다.
            policyCache.replace(blocked = p.blocked, whitelist = p.whitelist, blockedAt = p.blockedAt, guardian = DEMO_GUARDIAN_NAME)
            // mock 모드: 이 프로세스의 fake 는 씨앗값만 알므로 곧 도는 sync 가 저장된 차단을 지운다 → fake 에도 심는다(dev 전용 배선).
            if (BuildConfig.USE_FAKE_API) (NetworkModule.coreApi as? com.meomchit.network.fake.FakeCoreApi)?.devSeedBlocked(p.blocked)
        }
        policyCache.onChanged = { store.save(it) }

        notifier = ScanNotifier(appContext)
        notifier.ensureChannels()

        scanPipeline = ScanPipeline(
            analysisApi = NetworkModule.analysisApi,
            coreApi = NetworkModule.coreApi,
            policyCache = policyCache,
            dao = scanDao,
            notifier = notifier,
            childId = DEMO_CHILD_ID,
            reportScope = scanScope,
            reportEvents = BuildConfig.APP_REPORTS_EVENTS,
        )
        mmsInbox = MmsInbox(appContext, scan = { sender, body, receivedAt, budgetMs ->
            scanPipeline.onMessage(sender, body, receivedAt, budgetMs)
        })
        // 프로세스가 뜰 때마다 걸려 있는지 본다 — 재부팅하면 예약이 사라진다. 시스템에 묻는 일이라 메인 스레드 밖에서 하고,
        // 문자를 검사하지 않는 보호자 휴대폰에는 걸지 않는다.
        if (!AppRole.isGuardian) scanScope.launch { MmsWatchJob.schedule(appContext) }

        policyRepository = PolicyRepository(NetworkModule.coreApi, policyCache)
        // 두 역할 다 자녀의 정책을 읽는다 — 보호자 홈의 "차단됨" 꼬리표가 이 캐시를 본다.
        policyRepository.syncInBackground(DEMO_CHILD_ID)

        // ⑤ 보호자 쪽 배관. 역할이 자녀여도 만들어 둔다(역할은 푸시가 올 때 PushInbox 가 본다).
        guardianNotifier = GuardianNotifier(appContext) { DEMO_CHILD_NAME }
        guardianNotifier.ensureChannel()
        guardianAlerts = GuardianAlertRepository(
            dao = guardianAlertDao,
            coreApi = NetworkModule.coreApi,
            policyCache = policyCache,
            guardianId = DEMO_GUARDIAN_ID,
        )
        pushInbox = PushInbox(
            alerts = guardianAlerts,
            guardianNotifier = guardianNotifier,
            policyRepository = policyRepository,
            myChildId = DEMO_CHILD_ID,
        )
    }
}
