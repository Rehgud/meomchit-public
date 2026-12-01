package com.meomchit.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.meomchit.MainActivity
import com.meomchit.R
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.history.GuardianAlertEntity
import com.meomchit.history.ORIGIN_QR
import com.meomchit.ui.GuardianAlertActivity
import com.meomchit.ui.screen.ScanRecords

/**
 * 보호자 휴대폰의 알림 — "○○ 님 휴대폰에 위험한 문자가 왔어요". 탭하면 G2 가 열린다.
 *
 * [ScanNotifier] 와 **별개 클래스·별개 채널·별개 태그**다. 기존 채널 설명은 자녀 시점("문자에서 위험한
 * 링크를 찾으면…")이라 보호자 휴대폰의 설정 화면에서 틀린 말이 되고, 태그를 같이 쓰면 보호자 알림이
 * 자녀 요약("위험한 링크가 있어요")에 묶여 요약 탭이 자녀 홈으로 간다.
 *
 * 규칙은 ScanNotifier 와 같다: 판정+지시 두 줄, 잠금화면에 URL 없음, 신호색·도형, 묶음 직접 생성,
 * 건별 requestCode. 이벤트 id 가 문자열이라 requestCode 는 `hashCode`, 그리고 `data` URI 로
 * `filterEquals` 까지 다르게 만든다 — extras 는 PendingIntent 동일성 비교에 안 들어간다.
 */
class GuardianNotifier(private val context: Context, private val childName: () -> String) {

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "가족 휴대폰 위험 알림", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "가족 휴대폰에 위험한 문자가 오거나 위험한 QR 코드를 찍으면 바로 알려드려요."
                enableVibration(true)
            }
        )
    }

    fun notifyAlert(alert: GuardianAlertEntity) {
        if (!canPost()) {
            Log.w(TAG, "알림 권한(POST_NOTIFICATIONS)이 없어 보호자 알림을 표시하지 못했다")
            return
        }
        val danger = alert.riskLevel == RiskLevel.DANGER.name
        val name = childName()
        // QR 코드는 자녀가 직접 찍은 것이다 — "문자가 왔어요"라고 하면 보호자가 문자 앱부터 찾는다(2026-10-25).
        val qr = alert.source == ORIGIN_QR
        val title = when {
            qr && danger -> "$name 님이 위험한 QR 코드를 찍었어요"
            qr -> "$name 님이 확인이 필요한 QR 코드를 찍었어요"
            danger -> "$name 님 휴대폰에 위험한 문자가 왔어요"
            else -> "$name 님 휴대폰에 확인이 필요한 문자가 왔어요"
        }
        // 링크 없는 위험 문자(url "")는 막을 링크가 없다 — G2 에 [차단하기]가 없다.
        val instruction = if (danger && alert.url.isNotEmpty()) "눌러서 차단할 수 있어요." else "눌러서 확인할 수 있어요."
        val who = alert.sender?.takeIf { it.isNotBlank() }?.let { "${ScanRecords.formatSender(it)}에서 온 문자예요." }
        val text = listOfNotNull(instruction, who).joinToString(" ")

        val key = alert.eventId.hashCode()
        val open = PendingIntent.getActivity(
            context, key,
            GuardianAlertActivity.intent(context, alert.eventId, alert.riskLevel).apply {
                data = Uri.parse("meomchit://event/${alert.eventId}")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(if (danger) R.drawable.ic_notification else R.drawable.ic_notification_caution)
            .setColor(if (danger) COLOR_DANGER else COLOR_CAUTION)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        val manager = NotificationManagerCompat.from(context)
        manager.notify(TAG_ALERT, key, n)
        manager.notify(TAG_ALERT, SUMMARY_ID, summary(name))
    }

    /**
     * 묶음의 머리. 탭하면 보호자 홈(G1)에서 목록 전체를 본다. 문구는 무엇이 묶였든 맞아야 한다 — 문자와 QR 코드가 섞이고
     * (2026-10-25 실기기: "위험한 문자가 여러 통"이 QR 알림 위에 떴다), 🟡 만 묶일 수도 있다.
     */
    private fun summary(name: String) =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(COLOR_DANGER)
            .setContentTitle("$name 님 휴대폰 알림이 여러 건 왔어요")
            .setContentIntent(
                PendingIntent.getActivity(
                    context, SUMMARY_ID,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

    private fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val CHANNEL = "meomchit.guardian"
        private const val TAG_ALERT = "event"
        private const val GROUP = "meomchit.event"
        private const val SUMMARY_ID = -1
        private const val TAG = "MeomchitPush"
        private const val COLOR_DANGER = 0xFF8E0000.toInt()
        private const val COLOR_CAUTION = 0xFFC77F00.toInt()
    }
}
