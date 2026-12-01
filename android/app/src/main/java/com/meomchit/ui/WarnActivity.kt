package com.meomchit.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import com.meomchit.ServiceLocator
import com.meomchit.analysis.BrowserHandoff
import com.meomchit.analysis.LinkVerdicts
import com.meomchit.analysis.ScanSource
import com.meomchit.analysis.model.LocalVerdict
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.history.ScanEntity
import com.meomchit.ui.component.DetailSheet
import com.meomchit.ui.component.Signal
import com.meomchit.ui.screen.BlockScreen
import com.meomchit.ui.screen.CheckingScreen
import com.meomchit.ui.screen.ScanRecords
import com.meomchit.ui.screen.WarnScreen
import com.meomchit.ui.theme.DangerSurface
import com.meomchit.ui.theme.Paper
import com.meomchit.ui.theme.ProvideTextSize
import com.meomchit.ui.theme.SurfaceCaution
import com.meomchit.ui.theme.edgeToEdgeOnPaper
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 경고·차단 화면 호스트. 들어오는 문이 셋이고, 셋은 **다른 순간**이다.
 *
 * | 문 | 언제 | 화면 |
 * |---|---|---|
 * | [scanIntent] | 문자 알림을 탭했다 (순간 A의 뒤) | **S3 경고** — 서버 판정과 근거를 보여준다 |
 * | [blockedIntent] | 차단된 링크를 눌렀다 (순간 B) | **S5 차단** — 보호자가 막았다고 알린다 |
 * | [checkIntent] | QR 코드 속 링크를 읽었다 | "확인하고 있어요" → 판정이 나오면 **S3**(🟢 포함) |
 *
 * 같은 문자라도 두 화면은 목적이 다르다. S3 는 *"이건 위험하니 열지 마세요"* 이고
 * S5 는 *"보호자가 이미 막았습니다"* 다. 그래서 S3 에는 "그래도 열기"가 있고
 * S5 에는 없다.
 */
class WarnActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        val checkUrl = intent?.getStringExtra(EXTRA_CHECK_URL)
        val scanId = intent?.getLongExtra(EXTRA_SCAN_ID, 0L) ?: 0L
        val level = runCatching { RiskLevel.valueOf(intent?.getStringExtra(EXTRA_RISK).orEmpty()) }
            .getOrDefault(RiskLevel.DANGER)

        // 시스템 바를 면 색에 맞춘다. **면 색을 먼저 알아야** 첫 프레임이 깜빡이지 않아서
        // riskLevel 만 인텐트로 같이 받는다(나머지는 Room 에서 읽는다).
        //
        // SystemBarStyle.dark = 밝은 아이콘(어두운 면 위), light = 어두운 아이콘(밝은 면 위).
        // 🔴 #8E0000 은 어두운 면, 🟡 #F0A500 은 밝은 면이다.
        // 확인 중·🟢 은 종이 면이라 휴대폰의 라이트/다크를 따른다. 신호 면은 두 모드에서 같다.
        when {
            checkUrl != null -> edgeToEdgeOnPaper()                                   // 확인 중 — 아직 판정이 없다
            scanId == 0L || level == RiskLevel.DANGER -> {                            // S5 차단 화면도 위험 면이다
                val argb = DangerSurface.toArgb()
                enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(argb), navigationBarStyle = SystemBarStyle.dark(argb))
            }
            level == RiskLevel.WARNING -> {
                val argb = SurfaceCaution.toArgb()
                enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(argb, argb), navigationBarStyle = SystemBarStyle.light(argb, argb))
            }
            else -> edgeToEdgeOnPaper()
        }
        super.onCreate(savedInstanceState)

        setContent {
            ProvideTextSize {
                when {
                    checkUrl != null -> CheckingLink(checkUrl, openIfSafe = intent.getBooleanExtra(EXTRA_OPEN_IF_SAFE, false))
                    scanId > 0L -> ScanWarning(scanId, level)
                    else -> BlockedLink()
                }
            }
        }
    }

    // ── QR 코드 속 링크를 확인하는 동안 ─────────────────────────

    /**
     * 판정이 나오면 같은 화면이 S3 로 바뀐다(차단으로 바뀌는 [showBlocked]와 같은 방식 — 면 색이 onCreate 에서 다시 잡힌다).
     *
     * @param openIfSafe 카메라 앱에서 링크를 눌러 온 경우. 사용자는 열려고 눌렀으니 🟢 이면 결과를 보여주지 않고 바로 연다 —
     *   링크 탭 경로의 "🟢 엔 앱이 안 보인다"와 같다. 확인 자체가 깨져도 연다(트램폴린의 fail-open).
     */
    @Composable
    private fun CheckingLink(url: String, openIfSafe: Boolean) {
        LaunchedEffect(url) {
            val r = runCatching { ServiceLocator.scanPipeline.checkLink(url) }
                .onFailure { Log.e(TAG, "QR 링크 확인 실패", it) }
                .getOrNull()
            when {
                openIfSafe && (r == null || r.second == RiskLevel.SAFE) -> {
                    BrowserHandoff.open(this@WarnActivity, Uri.parse(url))
                    finish()
                }
                r == null -> finish()
                else -> {
                    setIntent(scanIntent(this@WarnActivity, r.first, r.second))
                    recreate()
                }
            }
        }
        CheckingScreen(onClose = { finish() })
    }

    /**
     * S3 가 떠 있는 채로 다른 알림을 탭하면 singleTop 이라 여기로 온다. 인텐트를 갈아 끼우고
     * 다시 만든다 — 면 색(onCreate)도 새 riskLevel 로 잡힌다. 안 하면 새 문자 대신
     * 이전 문자의 경고가 그대로 남는다(2026-09-08 검수).
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    // ── S3 — 문자 알림에서 들어온 경고 ────────────────────────

    @Composable
    private fun ScanWarning(scanId: Long, level: RiskLevel) {
        // 불러오는 동안 칠할 면 — 시스템 바(onCreate)와 같은 색이라 첫 프레임이 깜빡이지 않는다.
        val surfaceColor = when (level) {
            RiskLevel.DANGER -> DangerSurface
            RiskLevel.WARNING -> SurfaceCaution
            else -> Paper
        }
        var row by remember { mutableStateOf<ScanEntity?>(null) }
        var missing by remember { mutableStateOf(false) }
        var detail by remember { mutableStateOf(false) }

        LaunchedEffect(scanId) {
            val loaded = runCatching { ServiceLocator.scanDao.byId(scanId) }.getOrNull()
            if (loaded == null) missing = true else row = loaded
        }
        // 이력이 지워졌는데 알림만 남아 있는 경우(스키마 재생성 등). 빈 화면을 보여주지 않는다.
        LaunchedEffect(missing) { if (missing) finish() }

        // 로딩 중에는 면 색만 칠한다. Room 로컬 읽기라 사실상 한 프레임이고,
        // 여기에 스피너를 두면 그 깜빡임이 오히려 "느리다"로 읽힌다.
        val e = row ?: run {
            Box(Modifier.fillMaxSize().background(surfaceColor))
            return
        }

        val signal = ScanRecords.signalOf(e.riskLevel)
        // 보호자가 막을 수 있는 링크(= "그래도 열기"가 있는 경고)는 서버 정책을 한 번 더 받아 본다. 보호자가 방금 막았으면
        // 차단 화면(S5)으로 바꾼다. 링크 탭은 휴대폰에 저장된 정책으로 판정하는데, 서버1이 자녀에게 POLICY_UPDATE 를
        // 보내기 전에는 앱을 다시 열기 전까지 옛 정책이 남아 "그래도 열기"로 보호자의 차단을 넘을 수 있었다
        // (2026-09-27 연동 시험). 서버 푸시(best-effort, 재시도 없음)가 생긴 뒤에도 둔다: 강제 종료·오프라인·늦은 푸시에서도 막는 안전망이다.
        // 링크 없는 문자(url 빈 문자열)는 열 것이 없다 — "그래도 열기"를 그리지 않는다(빈 Uri 를 브라우저에 넘기면 아무 일도 없다).
        val canOverride = e.decidedBy != ScanSource.LOCAL_BLOCK.name && e.url.isNotEmpty()
        val scope = rememberCoroutineScope()
        if (canOverride) LaunchedEffect(e.url) { blockedNow(e.url)?.let { showBlocked(e.url, it) } }
        WarnScreen(
            signal = signal,
            title = e.title,
            summary = e.summary,
            reasons = e.reasons,
            messageMeta = ScanRecords.messageMetaOf(e),
            // 보호자가 차단한 것은 사용자가 뒤집을 수 있는 결정이 아니다(S5와 같은 규칙).
            canOverride = canOverride,
            onClose = { finish() },
            onDetail = { detail = true },
            onOpenAnyway = {
                scope.launch {
                    // 열기 직전에 한 번 더 — 경고를 띄워 둔 사이 보호자가 막았을 수 있다. 서버에 못 닿으면 그대로 연다
                    // (사용자는 이미 두 번 확인했고, 오탐에서 가두면 앱을 지운다 — APP_UX_SPEC 4절).
                    blockedNow(e.url)?.let { showBlocked(e.url, it); return@launch }
                    // 🟡은 한 번 열기로 했으면 10분은 다시 묻지 않는다. 🔴는 매번 묻는다(LinkVerdicts).
                    if (signal == Signal.CAUTION) LinkVerdicts.allow(e.url)
                    val opened = BrowserHandoff.open(this@WarnActivity, Uri.parse(e.url))
                    if (opened) finish()
                    // 실패하면 화면을 그대로 둔다 — 아무 일도 안 일어나면 사용자는 앱이
                    // 고장 났다고 생각한다. 다른 브라우저가 없는 기기는 ⑥의 내장 뷰어 몫이다.
                }
            },
        )

        if (detail) {
            DetailSheet(
                title = e.title,
                signal = signal,
                meta = ScanRecords.messageMetaOf(e),
                url = e.url.ifEmpty { null },
                reasons = e.reasons,
                redirectChain = e.redirectChain,
                finalUrl = e.finalUrl,
                analysisId = e.analysisId,
                addressLabel = ScanRecords.addressLabelOf(e),
                onDismiss = { detail = false },
            )
        }
    }

    /** 서버 정책을 받아(최대 [RECHECK_MS]) 이 링크가 지금 보호자 차단인지. 못 받으면 가진 정책으로 판정한다. */
    private suspend fun blockedNow(url: String): LocalVerdict.Blocked? {
        withTimeoutOrNull(RECHECK_MS) { ServiceLocator.policyRepository.sync(ServiceLocator.DEMO_CHILD_ID) }
        return ServiceLocator.policyCache.judge(Uri.parse(url).host) as? LocalVerdict.Blocked
    }

    /** 같은 화면에서 S5 로 — 링크를 눌러 들어온 것과 같은 차단 화면이다(onNewIntent 와 같은 방식). */
    private fun showBlocked(url: String, verdict: LocalVerdict.Blocked) {
        setIntent(blockedIntent(this, Uri.parse(url), verdict))
        recreate()
    }

    // ── S5 — 차단된 링크를 눌렀을 때 ──────────────────────────

    @Composable
    private fun BlockedLink() {
        val guardian = intent?.getStringExtra(EXTRA_GUARDIAN) ?: "보호자"
        val blockedAt = formatBlockedAt(intent?.getStringExtra(EXTRA_BLOCKED_AT))
        val url = intent?.getStringExtra(EXTRA_URL)
        var detail by remember { mutableStateOf(false) }

        BlockScreen(
            guardianName = guardian,
            blockedAtText = blockedAt,
            onClose = { finish() },
            onDetail = { detail = true },
        )

        // 인텐트에 실려 온 것(주소·보호자·시각)만으로 시트를 연다 — 죽은 링크를 두지 않는다.
        // ⑥에서 정책 조회 결과(차단 사유 원문 등)가 생기면 여기에 더한다.
        if (detail) {
            DetailSheet(
                title = "보호자가 차단한 링크예요",
                signal = Signal.DANGER,
                meta = if (blockedAt != null) "$guardian 님이 ${blockedAt}에 차단" else "$guardian 님이 차단",
                url = url,
                reasons = listOf("$guardian 님이 차단해 둔 주소예요."),
                onDismiss = { detail = false },
            )
        }
    }

    /** "9월 2일 오후 3시 12분". 24시간제는 고령 사용자에게 변환을 한 번 더 요구한다.
     *  모르면 null — 화면이 그 행을 그리지 않는다. 하이픈("-") 하나는 읽을 수 없다. */
    private fun formatBlockedAt(iso: String?): String? {
        if (iso == null) return null
        return runCatching {
            OffsetDateTime.parse(iso)
                .toZonedDateTime()
                .withZoneSameInstant(java.time.ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M월 d일 a h시 m분", Locale.KOREA))
        }.getOrNull()
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_RULE = "rule"
        private const val EXTRA_GUARDIAN = "guardian"
        private const val EXTRA_BLOCKED_AT = "blockedAt"
        private const val EXTRA_SCAN_ID = "scanId"
        private const val EXTRA_RISK = "riskLevel"
        private const val EXTRA_CHECK_URL = "checkUrl"
        private const val EXTRA_OPEN_IF_SAFE = "openIfSafe"
        private const val TAG = "Meomchit"
        /** 경고를 연 뒤·열기 직전 정책 재확인의 시간 예산. 넘기면 가진 정책으로 판정한다. */
        private const val RECHECK_MS = 3_000L

        /** 순간 B — 차단된 링크를 눌렀다. 트램폴린(LinkGuardActivity)이 부른다. */
        fun blockedIntent(context: Context, url: Uri, verdict: LocalVerdict.Blocked): Intent =
            Intent(context, WarnActivity::class.java).apply {
                putExtra(EXTRA_URL, url.toString())
                putExtra(EXTRA_RULE, verdict.reason)
                putExtra(EXTRA_GUARDIAN, verdict.byGuardian)
                putExtra(EXTRA_BLOCKED_AT, verdict.blockedAtIso)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }

        /**
         * 순간 A의 뒤 — 문자 알림을 탭했다.
         *
         * `riskLevel` 을 같이 넘기는 것은 **첫 프레임의 면 색**을 정하기 위해서다.
         * Room 을 읽고 나서 색을 정하면 흰 화면이 한 번 번쩍인 뒤 빨개진다.
         */
        fun scanIntent(context: Context, scanId: Long, riskLevel: RiskLevel): Intent =
            Intent(context, WarnActivity::class.java).apply {
                putExtra(EXTRA_SCAN_ID, scanId)
                putExtra(EXTRA_RISK, riskLevel.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        /**
         * QR 코드 속 링크 — 앱 안 스캐너(QrScanActivity)가 읽었거나, 카메라 앱에서 눌러 트램폴린으로 왔다.
         * "확인하고 있어요"를 띄우고 판정([com.meomchit.analysis.ScanPipeline.checkLink])이 나오면 S3 로 바뀐다.
         */
        fun checkIntent(context: Context, url: String, openIfSafe: Boolean): Intent =
            Intent(context, WarnActivity::class.java).apply {
                putExtra(EXTRA_CHECK_URL, url)
                putExtra(EXTRA_OPEN_IF_SAFE, openIfSafe)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
