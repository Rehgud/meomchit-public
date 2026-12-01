package com.meomchit

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meomchit.analysis.ScanSource
import com.meomchit.dev.DevBar
import com.meomchit.dev.PushInjector
import com.meomchit.dev.SmsInjector
import com.meomchit.network.NetworkModule
import com.meomchit.network.fake.FakeSwitch
import com.meomchit.policy.AppRole
import com.meomchit.push.FcmToken
import com.meomchit.policy.BrowserRole
import com.meomchit.policy.ProtectionGate
import com.meomchit.policy.ProtectionGates
import com.meomchit.policy.Role
import com.meomchit.ui.GuardianAlertActivity
import com.meomchit.ui.QrScanActivity
import com.meomchit.ui.component.GateFeedback
import com.meomchit.ui.component.Signal
import com.meomchit.ui.screen.GuardianAlertRow
import com.meomchit.ui.screen.GuardianHomeScreen
import com.meomchit.ui.screen.HomeScreen
import com.meomchit.ui.screen.RoleScreen
import com.meomchit.ui.screen.ScanRecord
import com.meomchit.ui.screen.ScanRecords
import com.meomchit.ui.theme.AppTextSize
import com.meomchit.ui.theme.ProvideTextSize
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import com.meomchit.ui.theme.edgeToEdgeOnPaper

/**
 * S2 — 홈. 런처 액티비티.
 *
 * 반드시 루트 패키지에 둔다 — APP_DEV_PROCESS 2절의
 * `adb shell am start -n com.meomchit/.MainActivity` 가 `com.meomchit.MainActivity` 로
 * 해석되므로 ui/ 로 내리면 그 명령이 깨진다.
 */
class MainActivity : ComponentActivity() {

    /** 개발용: `--ez bare true` 면 개발용 띠 없이 시연 빌드 모양으로 그린다(화면 사진용). */
    private var devBare = false
    /** 개발용: `--ei home N` 이면 홈을 HomeStates[N] 으로 연다(화면 사진용). */
    private var devHome = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        if (BuildConfig.UI_PLAYGROUND) {
            devBare = intent?.getBooleanExtra("bare", false) == true
            devHome = intent?.getIntExtra("home", 0) ?: 0
        }
        // 개발 빌드는 상단이 보라색 개발용 띠라 상태바 아이콘을 밝게 둔다.
        // 시연 빌드(UI_PLAYGROUND=false)는 바탕색을 따른다 — 휴대폰이 다크면 밝은 아이콘.
        if (BuildConfig.UI_PLAYGROUND && !devBare) {
            enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(DevBarScrim))
        } else {
            edgeToEdgeOnPaper()
        }
        super.onCreate(savedInstanceState)

        // 개발용: `adb shell am start -n com.meomchit/.MainActivity --es role GUARDIAN` 으로 역할을 미리 세팅한다.
        if (BuildConfig.UI_PLAYGROUND) {
            intent?.getStringExtra("role")?.let { r -> Role.entries.firstOrNull { it.name == r }?.let { AppRole.set(this, it) } }
            // 개발용: `--es qr "https://…"` — 카메라 없이 QR 코드를 읽은 셈 친다(에뮬레이터). 홈이 떠 있으면 onNewIntent 라 안 탄다 — am start -S 로.
            intent?.getStringExtra(QrScanActivity.EXTRA_DEV_TEXT)?.let { qr ->
                startActivity(Intent(this, QrScanActivity::class.java).putExtra(QrScanActivity.EXTRA_DEV_TEXT, qr))
            }
        }

        setContent {
            ProvideTextSize {
                val context = LocalContext.current
                when (AppRole.current) {
                    // S1 — 역할을 고르면 같은 액티비티가 홈으로 다시 그려진다.
                    null -> RoleScreen(
                        onChild = { AppRole.set(context, Role.CHILD) },
                        onGuardian = { AppRole.set(context, Role.GUARDIAN) },
                    )
                    Role.GUARDIAN -> GuardianHome()
                    Role.CHILD -> Home()
                }
            }
        }
    }

    /**
     * ⑧ 홈이 보일 때마다 FCM 토큰을 서버1에 다시 알린다. 앱 시작이 아니라 여기인 이유: 실패(서버가 아직 안 떴다·
     * LAN 이 바뀌었다)를 재시도할 기회가 프로세스 재시작뿐이면, 프로세스가 살아 있는 동안 위험 알림이 조용히
     * 사라진다(서버는 토큰 없던 때의 이벤트를 소급 발송하지 않는다). 같은 토큰 재등록은 서버가 200 으로 받는다.
     */
    override fun onResume() {
        super.onResume()
        FcmToken.sync(this, "resume")
    }

    /** G1 호스트 — 보호자 모드 홈. 관문은 알림 하나뿐이고, 화면에 돌아올 때마다 알림 목록·정책을 다시 읽는다. */
    @Composable
    private fun GuardianHome() {
        val context = LocalContext.current
        val repo = ServiceLocator.guardianAlerts
        val rows by remember { repo.observeRecent() }.collectAsStateWithLifecycle(emptyList())
        var syncState by remember { mutableStateOf<Boolean?>(null) }
        var missingNotification by remember { mutableStateOf(ProtectionGates.firstMissing(context) == ProtectionGate.NOTIFICATION) }
        var gateFeedback by remember { mutableStateOf<GateFeedback?>(null) }

        fun refreshGate(granted: Boolean? = null) {
            val nowMissing = ProtectionGates.firstMissing(context) == ProtectionGate.NOTIFICATION
            gateFeedback = when {
                granted == false && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) ->
                    GateFeedback.NeedsSettings(ProtectionGate.NOTIFICATION)
                granted == false -> GateFeedback.Denied(ProtectionGate.NOTIFICATION)
                // 화면에 돌아온 것뿐이고 아직 꺼져 있다 — 방금 한 말을 지우지 않는다(자녀 홈의 refreshGates 와 같은 까닭).
                granted == null && nowMissing -> gateFeedback
                else -> null
            }
            missingNotification = nowMissing
        }

        val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refreshGate(it) }

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    refreshGate()
                    ServiceLocator.scanScope.launch {
                        runCatching { ServiceLocator.policyRepository.sync(ServiceLocator.DEMO_CHILD_ID) }
                        runCatching { repo.refresh(ServiceLocator.DEMO_CHILD_ID) }
                        syncState = repo.lastSyncOk
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        var offline by remember { mutableStateOf(FakeSwitch.offline) }

        Column(Modifier.fillMaxSize()) {
            if (BuildConfig.UI_PLAYGROUND && !devBare) {
                DevBar(
                    index = 0, total = 1, stateName = "보호자 모드",
                    apiTarget = NetworkModule.describe,
                    onPrev = {}, onNext = {},
                    onInjectSms = {},
                    offline = offline,
                    onToggleOffline = { offline = !offline; FakeSwitch.offline = offline },
                    showStates = false,
                    onInjectPush = { PushInjector.injectForCurrentRole() },
                    onResetRole = { AppRole.clear(context) },
                )
            }
            val consume = if (BuildConfig.UI_PLAYGROUND && !devBare) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier
            Box(consume) {
                GuardianHomeScreen(
                    childName = ServiceLocator.DEMO_CHILD_NAME,
                    alerts = rows.map { a ->
                        val blocked = a.status == com.meomchit.history.AlertStatus.BLOCKED || repo.isBlockedByPolicy(a)
                        val tag = when {
                            blocked -> "차단됨"
                            // 링크 없는 위험 문자는 [확인했어요]로 닫힌다 — "괜찮음"은 반대 뜻이 된다.
                            a.status == com.meomchit.history.AlertStatus.CLOSED -> if (a.url.isEmpty()) "확인함" else "괜찮음"
                            else -> "확인 필요"
                        }
                        GuardianAlertRow(
                            id = a.eventId,
                            title = when {
                                a.source == com.meomchit.history.ORIGIN_QR -> "QR 코드"
                                else -> a.sender?.takeIf { it.isNotBlank() }?.let { "${ScanRecords.formatSender(it)}에서 온 문자" } ?: "보낸 번호가 없는 문자"
                            },
                            meta = listOfNotNull(ScanRecords.whenText(a.createdAt).ifBlank { null }, tag).joinToString(" · "),
                            signal = ScanRecords.signalOf(a.riskLevel),
                            needsAction = !blocked && a.status == com.meomchit.history.AlertStatus.OPEN,
                        )
                    },
                    serverUnavailable = syncState == false,
                    loading = syncState == null && rows.isEmpty(),
                    missingNotification = missingNotification,
                    gateFeedback = gateFeedback,
                    onEnableNotification = {
                        val needsSettings = gateFeedback is GateFeedback.NeedsSettings
                        when {
                            needsSettings -> context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                            )
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onOpen = { row ->
                        val a = rows.firstOrNull { it.eventId == row.id } ?: return@GuardianHomeScreen
                        context.startActivity(GuardianAlertActivity.intent(context, a.eventId, a.riskLevel))
                    },
                    textSize = AppTextSize.current,
                    onTextSize = { AppTextSize.set(context, it) },
                )
            }
        }
    }

    @Composable
    private fun Home() {
        val context = LocalContext.current

        // ── 실제 데이터 ─────────────────────────────────────
        // 하루 경계(오늘 0시)는 화면에 돌아올 때마다 다시 잡는다. `remember {}` 로 한 번만
        // 계산하면 앱을 켜 둔 채 자정을 넘겼을 때 "오늘 검사한 문자"가 어제 것을 계속 센다.
        var todayStart by remember { mutableLongStateOf(startOfToday()) }
        val dao = ServiceLocator.scanDao
        val history by remember { dao.recent(RECENT_LIMIT) }.collectAsStateWithLifecycle(emptyList())
        val scannedToday by remember(todayStart) { dao.countSince(todayStart) }.collectAsStateWithLifecycle(0)
        val dangerToday by remember(todayStart) { dao.countDangerSince(todayStart) }.collectAsStateWithLifecycle(0)
        val cautionToday by remember(todayStart) { dao.countCautionSince(todayStart) }.collectAsStateWithLifecycle(0)
        val uncheckedToday by remember(todayStart) { dao.countUncheckedSince(todayStart) }.collectAsStateWithLifecycle(0)

        // ── 관문(권한·역할) ─────────────────────────────────
        // 사용자가 설정 화면을 다녀올 수 있으므로 화면에 돌아올 때마다 다시 읽는다.
        var missingGate by remember { mutableStateOf(ProtectionGates.firstMissing(context)) }
        var gateFeedback by remember { mutableStateOf<GateFeedback?>(null) }

        // 관문 상태가 바뀌면 방금 무슨 일이 있었는지 홈에 알린다(HomeScreen.GateFeedback).
        fun refreshGates(granted: Boolean? = null) {
            val before = missingGate
            val after = ProtectionGates.firstMissing(context)
            missingGate = after
            gateFeedback = when {
                before != null && after != null && before != after -> GateFeedback.JustPassed(before)
                granted == false && before != null -> {
                    val perm = permissionOf(before)
                    // 거부 직후 rationale 이 false 면 "다시 묻지 않음"이다 — 다이얼로그가 더는 안 뜬다.
                    if (perm != null && !shouldShowRequestPermissionRationale(perm)) GateFeedback.NeedsSettings(before)
                    else GateFeedback.Denied(before)
                }
                // 화면에 돌아온 것뿐이고 관문도 그대로다 — 방금 한 말을 지우지 않는다. 권한 대화상자의 결과는 onResume 보다
                // 먼저 와서, 여기서 지우면 "문자 검사를 켰어요."·"방금 화면에서 '허용'을…"이 뜨자마자 사라졌다(2026-10-25 실측).
                granted == null && before == after -> gateFeedback
                else -> null
            }
        }

        val recheckingNow by ServiceLocator.scanPipeline.recheckInProgress.collectAsStateWithLifecycle()

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    refreshGates()
                    todayStart = startOfToday()
                    // 서버에 못 닿았던 오늘치 문자를 다시 묻는다(④(b)). 대상이 없으면 즉시 끝난다.
                    // 정책도 다시 받는다(⑤) — 푸시를 놓친 기기가 앱만 열어도 보호자의 차단을 따라잡는다.
                    ServiceLocator.scanScope.launch {
                        runCatching { ServiceLocator.policyRepository.sync(ServiceLocator.DEMO_CHILD_ID) }
                        runCatching { ServiceLocator.scanPipeline.recheckUnconfirmed(startOfToday()) }
                        // 장문 문자는 문자 앱의 보관함에서 읽는다. 내려받기가 늦어 도착 알림 때 못 본 것을 여기서 따라잡고,
                        // 권한을 처음 받았으면 어디서부터 볼지(지금까지 온 것은 빼고)를 여기서 잡는다.
                        runCatching { ServiceLocator.mmsInbox.drain() }
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted -> refreshGates(granted) }

        // 문자 관문은 권한이 셋이다(단문 + 장문·MMS). 같은 그룹이라 대화상자는 하나다.
        val smsPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { granted -> refreshGates(granted.values.all { it }) }

        // 역할 요청은 반드시 결과를 받는 형태로 던진다 — startActivity 로 던지면
        // 호출자 패키지가 null 이라 시스템이 다이얼로그 없이 조용히 끝낸다(①.5 확인).
        val roleLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            val stillMissing = ProtectionGates.firstMissing(context) == ProtectionGate.BROWSER
            refreshGates()
            if (stillMissing) gateFeedback = GateFeedback.Denied(ProtectionGate.BROWSER)
        }

        // ── 개발용 상태 전환 ───────────────────────────────
        var index by remember { mutableIntStateOf(devHome.coerceIn(0, HomeStates.lastIndex)) }
        val state = HomeStates[index]
        val live = state.live

        var offline by remember { mutableStateOf(FakeSwitch.offline) }

        // 개발용 띠는 제품 화면 **밖**에서 조립한다. HomeScreen 에는 개발용 코드가 한 줄도 없다.
        Column(Modifier.fillMaxSize()) {
            if (BuildConfig.UI_PLAYGROUND && !devBare) {
                DevBar(
                    index = index,
                    total = HomeStates.size,
                    stateName = state.name,
                    apiTarget = NetworkModule.describe,
                    onPrev = { index = (index - 1 + HomeStates.size) % HomeStates.size },
                    onNext = { index = (index + 1) % HomeStates.size },
                    onInjectSms = { SmsInjector.injectNext() },
                    offline = offline,
                    onToggleOffline = { offline = !offline; FakeSwitch.offline = offline },
                    onInjectPush = { PushInjector.injectForCurrentRole() },
                )
            }
            // windowInsetsPadding 의 소비는 **자손**에게만 전달된다. DevBar 가 상태바 인셋을 먹어도
            // 형제인 HomeScreen 은 모르므로 여기서 명시적으로 소비한다 — 안 하면 개발 빌드 홈이
            // 상단 여백을 두 번(52dp 더) 먹고, 그 스크린샷을 보고 screenTop 을 줄이면 시연 빌드가 틀어진다.
            val consume = if (BuildConfig.UI_PLAYGROUND && !devBare) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier
            Box(consume) {
                val effectiveGate = state.forcedGate ?: missingGate
                HomeScreen(
                    guardianName = if (live) ServiceLocator.policyCache.guardianName else state.guardianName,
                    scannedToday = if (live) scannedToday else state.scanned,
                    dangerToday = if (live) dangerToday else state.danger,
                    cautionToday = if (live) cautionToday else state.caution,
                    records = if (live) history.map(ScanRecords::toRecord) else state.records,
                    // 개발용으로 관문을 강제로 막아볼 수 있게 하되, 평소에는 실제 상태를 따른다.
                    missingGate = effectiveGate,
                    // 서버 없음은 추측하지 않는다 — 마지막 검사가 실제로 서버에 못 닿았을 때만.
                    // (로컬 차단·화이트리스트 히트는 서버를 안 타지만 그건 축소 동작이 아니다.
                    //  분석 보류(SERVER_PENDING)는 서버에 닿았으니 "이 휴대폰에서만"이 거짓이다 — 그건 uncheckedToday 가 센다.)
                    // QR 코드는 빼고 마지막 **문자**로 본다 — 이 줄 아래 "앱을 열면 다시 확인해요"는 문자만 다시 확인한다.
                    // **오늘 온 문자만** 본다(2026-10-25 폴드 실기기): 며칠 전 마지막 문자가 서버 없이 판정된 채로 남아, 서버가 멀쩡한데도
                    // 새 문자가 올 때까지 "이 휴대폰에서만 검사하고 있어요"가 떠 있었다. 다시 확인(recheckUnconfirmed)도 오늘 것만 한다.
                    serverUnavailable = if (live) {
                        history.firstOrNull { it.origin == null }?.takeIf { it.receivedAt >= todayStart }?.decidedBy == ScanSource.ON_DEVICE.name
                    } else {
                        state.serverDown
                    },
                    // 하드코딩 상태에서는 "서버 없음" 상태만 확인 못 한 것으로 친다.
                    uncheckedToday = if (live) uncheckedToday else if (state.serverDown) 1 else 0,
                    recheckingNow = live && recheckingNow,
                    gateFeedback = state.forcedFeedback ?: gateFeedback,
                    onEnableProtection = {
                        val needsSettings = (gateFeedback as? GateFeedback.NeedsSettings)?.gate == missingGate
                        when {
                            // 영구 거부 — 다이얼로그가 더는 안 뜨므로 설정 화면으로 보낸다.
                            needsSettings && missingGate != ProtectionGate.BROWSER ->
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                                )
                            missingGate == ProtectionGate.SMS ->
                                smsPermissionLauncher.launch(ProtectionGates.SMS_PERMISSIONS)
                            missingGate == ProtectionGate.NOTIFICATION ->
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            else -> {
                                val intent = BrowserRole.requestIntent(context)
                                if (intent != null) roleLauncher.launch(intent)
                                else context.startActivity(BrowserRole.settingsIntent())
                            }
                        }
                    },
                    // S6 페어링(⑦) 전까지 null — 눌러도 아무 일 없는 버튼을 홈에 두지 않는다.
                    onConnectGuardian = null,
                    onScanQr = { context.startActivity(Intent(context, QrScanActivity::class.java)) },
                    textSize = AppTextSize.current,
                    onTextSize = { AppTextSize.set(context, it) },
                )
            }
        }
    }

    private fun permissionOf(gate: ProtectionGate): String? = when (gate) {
        ProtectionGate.SMS -> Manifest.permission.RECEIVE_SMS
        ProtectionGate.NOTIFICATION ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null
        ProtectionGate.BROWSER -> null
    }

    private fun startOfToday(): Long =
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private companion object {
        const val RECENT_LIMIT = 20
    }
}

private data class HomeState(
    val name: String,
    val guardianName: String?,
    val scanned: Int,
    val danger: Int,
    val records: List<ScanRecord>,
    val caution: Int = 0,
    val serverDown: Boolean = false,
    val forcedGate: ProtectionGate? = null,
    val forcedFeedback: GateFeedback? = null,
    /** true 면 이 상태는 하드코딩이 아니라 **실제 Room 이력·실제 권한 상태**를 보여준다. */
    val live: Boolean = false,
)

private val SampleRecords = listOf(
    ScanRecord(
        title = "국민지원금 신청 안내",
        meta = "오후 11:05 · 차단됨",
        signal = Signal.DANGER,
        url = "http://kbstarr-security.tk/login",
        reasons = listOf(
            "만들어진 지 3일밖에 안 된 주소예요.",
            "국민은행 공식 주소와 아주 비슷하게 흉내 냈어요.",
            "비밀번호를 입력하게 하는 화면이 있어요.",
        ),
    ),
    ScanRecord(
        title = "CJ대한통운 배송 안내 도착",
        meta = "오후 2:20",
        signal = Signal.SAFE,
        url = "https://www.cjlogistics.com/ko/tool/parcel",
        reasons = listOf("오래전부터 쓰이는 공식 배송 조회 주소예요."),
    ),
    ScanRecord(
        title = "택배 주소 확인 요청",
        meta = "어제 오전 9:41",
        signal = Signal.CAUTION,
        url = "http://bit.ly/test123",
        reasons = listOf(
            "짧게 줄인 주소라 어디로 가는지 미리 알 수 없어요.",
            "보낸 번호가 저장되지 않은 번호예요.",
        ),
    ),
    // 홈 카드는 3건까지라 [검사 기록 전체 보기]가 나오려면 더 있어야 한다.
    ScanRecord(
        title = "우체국 등기 도착 안내",
        meta = "어제 오전 8:02",
        signal = Signal.SAFE,
        url = "https://service.epost.go.kr",
        reasons = listOf("오래전부터 쓰이는 공식 주소예요."),
    ),
    ScanRecord(
        title = "건강보험 환급금 조회 안내",
        meta = "10월 22일 오후 4:30",
        signal = Signal.CAUTION,
        url = "http://buly.kr/abc",
        reasons = listOf("짧게 줄인 주소라 어디로 가는지 미리 알 수 없어요."),
    ),
)

/**
 * 홈 상태들. APP_UX_SPEC 5절이 "한 화면이 정상 상태 하나만 갖는 일이 없어야 한다"고
 * 못박았다. 여기 나열된 것이 그 상태 전부이고, 각각을 눈으로 확인할 수 있어야 설계가 닫힌다.
 *
 * **0번은 하드코딩이 아니라 실제 데이터다**(③단계). `adb emu sms send` 로 문자를 넣으면
 * 여기에 쌓인다. 1번부터가 손으로 넘겨보는 하드코딩 상태다 — 실제 데이터로는
 * "위험 0건인 날"이나 "이력 0건"을 원할 때 만들어낼 수가 없어서 둘 다 필요하다.
 */
private val HomeStates = listOf(
    HomeState("실제 데이터", null, 0, 0, emptyList(), live = true),
    HomeState("연결됨·위험1", "보호자1", 12, 1, SampleRecords),
    HomeState("연결됨·위험0", "보호자1", 12, 0, SampleRecords.drop(1)),
    HomeState("연결됨·주의1", "보호자1", 12, 0, SampleRecords.drop(1), caution = 1),
    HomeState("보호 꺼짐(브라우저)", "보호자1", 12, 1, SampleRecords, forcedGate = ProtectionGate.BROWSER),
    HomeState("보호 꺼짐(문자)", "보호자1", 12, 1, SampleRecords, forcedGate = ProtectionGate.SMS),
    HomeState("보호 꺼짐(알림)", "보호자1", 12, 1, SampleRecords, forcedGate = ProtectionGate.NOTIFICATION),
    HomeState(
        "문자 켬 → 알림", "보호자1", 12, 1, SampleRecords,
        forcedGate = ProtectionGate.NOTIFICATION, forcedFeedback = GateFeedback.JustPassed(ProtectionGate.SMS),
    ),
    HomeState(
        "문자 거부 직후", "보호자1", 12, 1, SampleRecords,
        forcedGate = ProtectionGate.SMS, forcedFeedback = GateFeedback.Denied(ProtectionGate.SMS),
    ),
    HomeState(
        "문자 영구 거부", "보호자1", 12, 1, SampleRecords,
        forcedGate = ProtectionGate.SMS, forcedFeedback = GateFeedback.NeedsSettings(ProtectionGate.SMS),
    ),
    HomeState("미연결", null, 12, 1, SampleRecords),
    HomeState("이력 0건", "보호자1", 0, 0, emptyList()),
    HomeState("서버 없음", "보호자1", 12, 1, SampleRecords, serverDown = true),
    HomeState("첫 실행", null, 0, 0, emptyList(), forcedGate = ProtectionGate.SMS),
)

/** DevBar 배경과 같은 값. 개발 빌드에서 상태바 대비를 맞추기 위한 것뿐이다. */
private const val DevBarScrim = 0xFF6650A4.toInt()
