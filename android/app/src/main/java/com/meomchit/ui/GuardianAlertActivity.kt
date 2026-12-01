package com.meomchit.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import com.meomchit.ServiceLocator
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.history.AlertStatus
import com.meomchit.history.GuardianAlertEntity
import com.meomchit.history.ORIGIN_QR
import com.meomchit.ui.component.DetailSheet
import com.meomchit.ui.screen.BlockState
import com.meomchit.ui.screen.GuardianAlertScreen
import com.meomchit.ui.screen.ScanRecords
import com.meomchit.ui.theme.DangerSurface
import com.meomchit.ui.theme.ProvideTextSize
import com.meomchit.ui.theme.SurfaceCaution
import kotlinx.coroutines.launch

/**
 * G2 호스트. 들어오는 문은 둘 — 보호자 알림 탭(주 경로)·G1 행 탭. 둘 다 eventId 하나로 온다.
 *
 * WarnActivity 와 같은 꼴: 면 색을 인텐트의 riskLevel 로 먼저 정해 첫 프레임이 깜빡이지 않게 하고,
 * singleTop + onNewIntent → recreate 로 두 번째 알림이 이전 이벤트를 물지 않게 한다.
 */
class GuardianAlertActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        val level = runCatching { RiskLevel.valueOf(intent?.getStringExtra(EXTRA_RISK).orEmpty()) }.getOrDefault(RiskLevel.DANGER)
        val surface = if (level == RiskLevel.WARNING) SurfaceCaution else DangerSurface
        val argb = surface.toArgb()
        if (surface == DangerSurface) {
            enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(argb), navigationBarStyle = SystemBarStyle.dark(argb))
        } else {
            enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(argb, argb), navigationBarStyle = SystemBarStyle.light(argb, argb))
        }
        super.onCreate(savedInstanceState)
        val eventId = intent?.getStringExtra(EXTRA_EVENT_ID)
        if (eventId == null) { finish(); return }

        setContent {
            ProvideTextSize {
                var alert by remember { mutableStateOf<GuardianAlertEntity?>(null) }
                var missing by remember { mutableStateOf(false) }
                var state by remember { mutableStateOf(BlockState.Deciding) }
                var detail by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                val repo = ServiceLocator.guardianAlerts

                LaunchedEffect(eventId) {
                    val a = runCatching { repo.byId(eventId) }.getOrNull()
                    if (a == null) missing = true
                    else {
                        alert = a
                        if (a.status == AlertStatus.BLOCKED || repo.isBlockedByPolicy(a)) state = BlockState.Blocked
                    }
                }
                LaunchedEffect(missing) { if (missing) finish() }

                val a = alert ?: run {
                    Box(Modifier.fillMaxSize().background(surface))
                    return@ProvideTextSize
                }
                val signal = ScanRecords.signalOf(a.riskLevel)
                val meta = messageMeta(a)

                GuardianAlertScreen(
                    childName = ServiceLocator.DEMO_CHILD_NAME,
                    signal = signal,
                    messageMeta = meta,
                    reasons = a.reasons,
                    state = state,
                    onBlock = {
                        if (state == BlockState.Deciding || state == BlockState.Failed) {
                            state = BlockState.Blocking
                            scope.launch {
                                val ok = runCatching { repo.block(a) }.getOrDefault(false)
                                state = if (ok) BlockState.Blocked else BlockState.Failed
                            }
                        }
                    },
                    onDetail = { detail = true },
                    onOk = { scope.launch { runCatching { repo.close(a) }; finish() } },
                    onClose = { finish() },
                    linkless = a.url.isEmpty(),
                    fromQr = a.source == ORIGIN_QR,
                )

                if (detail) {
                    // 계약 8-1: 이벤트 url 은 실제 도착지다. "문자에 있던 주소"로 잘못 붙이지 않는다.
                    DetailSheet(
                        title = when {
                            a.url.isEmpty() -> if (signal == com.meomchit.ui.component.Signal.DANGER) "위험한 문자예요" else "확인이 필요한 문자예요"
                            else -> if (signal == com.meomchit.ui.component.Signal.DANGER) "위험한 링크예요" else "확인이 필요한 링크예요"
                        },
                        signal = signal,
                        meta = meta,
                        url = null,
                        reasons = a.reasons,
                        finalUrl = a.url.ifEmpty { null },
                        analysisId = a.analysisId,
                        onDismiss = { detail = false },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    private fun messageMeta(a: GuardianAlertEntity): String {
        val time = ScanRecords.whenText(a.createdAt)
        // QR 코드에는 보낸 사람이 없다 — 언제 찍었는지만(자녀 S3 의 "확인한 QR 코드"와 같은 자리).
        if (a.source == ORIGIN_QR) return if (time.isNotBlank()) "${time}에 찍은 QR 코드" else "찍은 QR 코드"
        val sender = a.sender?.takeIf { it.isNotBlank() }?.let(ScanRecords::formatSender)
        return when {
            sender != null && time.isNotBlank() -> "$time · ${sender}에서 온 문자"
            sender != null -> "${sender}에서 온 문자"
            time.isNotBlank() -> "${time}에 받은 문자"
            else -> "받은 문자"
        }
    }

    companion object {
        private const val EXTRA_EVENT_ID = "eventId"
        private const val EXTRA_RISK = "riskLevel"

        fun intent(context: Context, eventId: String, riskLevel: String? = null): Intent =
            Intent(context, GuardianAlertActivity::class.java).apply {
                putExtra(EXTRA_EVENT_ID, eventId)
                if (riskLevel != null) putExtra(EXTRA_RISK, riskLevel)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
