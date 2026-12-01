package com.meomchit.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.meomchit.MainActivity
import com.meomchit.R
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.ui.WarnActivity
import com.meomchit.ui.screen.ScanRecords

/**
 * 순간 A — **문자가 도착했을 때** 알리는 유일한 수단.
 *
 * APP_UX_SPEC 1절이 P0 방식을 알림으로 확정했다. 오버레이(`SYSTEM_ALERT_WINDOW`)는
 * 시연 리허설에서 "작아서 안 보인다"가 실제 문제가 될 때만 얹는다 — 미리 만들지 않는다.
 * 전체화면 인텐트는 Android 14 에서 통화·알람 앱으로 제한되므로 **의존하지 않는다.**
 *
 * ## 다섯 가지 결정
 *
 * 1. **🟢 은 알리지 않는다.** 이 클래스는 SAFE 를 받으면 아무 일도 하지 않는다.
 *    정상 문자마다 "안전합니다"를 띄우면 경보 피로로 제품이 죽는다(APP_UX_SPEC 2절).
 * 2. **채널을 위험/주의 둘로 나눈다.** 🔴만 heads-up(IMPORTANCE_HIGH)이고 🟡은 조용하다.
 *    한 채널로 묶으면 사용자가 🟡이 성가셔서 끄는 순간 🔴도 같이 죽는다.
 * 3. **묶음(그룹)을 우리가 만든다.** 아래 참조.
 * 4. **알림 본문은 앱이 쓴 문장 두 줄이 전부다.** 판정 근거(`detailReasons`)를 여기 넣지 않는다 —
 *    그 문장은 **서버가 쓴 텍스트**라 호스트명이 들어올 수 있고, 알림은 잠금화면에 그대로 뜬다.
 *    다만 **어느 문자인지는 말한다**(2026-09-08). 알림창에 문자 앱 알림이 셋 떠 있으면
 *    "문자 속 링크를 열지 마세요"가 어느 것인지 알 수 없다. 발신번호는 문자 앱 알림에 이미
 *    공개돼 있어 잠금화면 노출이 새로 늘지 않는다. 지시가 먼저, 식별이 뒤 — 접힌 알림이
 *    한 줄에서 잘려도 "열지 마세요"는 남는다.
 * 5. **알림도 신호등이다**(2026-09-08). 색(setColor)과 도형(팔각형/삼각형)이 판정을 따른다.
 *    안 주면 시스템 강조색(청록) 원 안의 팔각형이 🔴·🟡에 똑같이 붙는다 — 경고를 처음 만나는
 *    자리에서만 DESIGN 3절의 3중 표시가 깨져 있었다.
 *
 * ## 왜 그룹을 직접 만드나 — 안 만들었더니 경고가 사라졌다
 *
 * 알림을 그룹 없이 2건 띄우면 **시스템이 알아서 묶는다.** 그 자동 묶음에는
 * contentIntent 가 없어서, 사용자가 묶음을 탭하면 경고 화면이 아니라 **앱 런처
 * 화면(홈)이 열리고 알림 2건이 통째로 사라진다.** 에뮬레이터에서 실제로 재현했다.
 *
 * 그래서 묶음을 우리가 만든다. 자식 알림은 각자 자기 건의 S3 로 가고, 요약 알림만 홈(이력 목록)으로
 * 간다 — **"여러 건"의 올바른 답은 목록이지 그중 아무거나가 아니다.** 요약의 채널·제목·색은
 * 묶음 안에 🔴이 하나라도 있으면 🔴을 따른다(삼성 One UI 는 접힌 묶음에 요약 제목을 보여준다).
 */
// open — 판정 경로 단위 테스트(ScanPipelineAnalysisIdTest)가 알림만 빼고 돌린다. JVM 에서는 알림 권한 확인부터 터진다.
open class ScanNotifier(private val context: Context) {

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_DANGER, "위험한 문자 알림", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "위험한 문자를 찾으면 바로 알려드려요."
                enableVibration(true)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_WARNING, "확인이 필요한 문자 알림", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "확실하지는 않지만 한 번 더 보면 좋을 문자를 알려드려요."
            }
        )
    }

    /**
     * @param scanId 이력 행 id. 알림을 탭하면 그 건의 상세가 열린다.
     *   탭해도 아무 일이 없는 알림을 만들지 않는다 — 죽은 버튼과 같은 문제다.
     * @param sender 발신자 원문. 번호면 하이픈을 넣어 보여주고, 없으면 식별 문장을 뺀다.
     * @param linkless 링크 없는 문자를 본문만으로 판정했다. "링크를 열지 마세요"는 찾을 링크가 없는 지시가 된다.
     */
    open fun notifyScan(scanId: Long, riskLevel: RiskLevel, sender: String? = null, linkless: Boolean = false) {
        if (riskLevel == RiskLevel.SAFE) return
        if (!canPost()) {
            // 권한이 없으면 notify() 는 조용히 무시된다. 조용히 지나가면 시연에서
            // "왜 알림이 안 뜨지"를 디버깅하게 되므로 반드시 로그를 남긴다.
            Log.w(TAG, "알림 권한(POST_NOTIFICATIONS)이 없어 표시하지 못했다 — 홈에서 켤 수 있다")
            return
        }

        val danger = riskLevel == RiskLevel.DANGER
        // 🔴는 지시형, 🟡는 권유형. 확인된 위험에서는 명확함이 존중이다(APP_WRITING 2절 ⑥). 링크 없는 문자 문장은 서버2와 같다.
        val title = when {
            linkless -> if (danger) "위험한 문자가 왔어요" else "확인이 필요한 문자예요"
            else -> if (danger) "위험한 링크가 왔어요" else "확인이 필요한 링크예요"
        }
        val instruction = when {
            linkless -> if (danger) "이 문자가 시키는 대로 하지 마세요." else "답하기 전에 한 번 더 확인해 주세요."
            else -> if (danger) "문자 속 링크를 열지 마세요." else "열기 전에 한 번 더 확인해 주세요."
        }
        val who = sender?.takeIf { it.isNotBlank() }?.let { "${ScanRecords.formatSender(it)}에서 온 문자예요." }
        val text = listOfNotNull(instruction, who).joinToString(" ")

        // 탭하면 **경고 화면(S3)** 이 열린다. 홈이 아니다 — 사용자가 반응하고 있는 것은
        // "위험한 링크가 왔어요"이고, 그 답은 판정과 근거지 앱의 첫 화면이 아니다.
        // PendingIntent 동일성은 (requestCode + Intent.filterEquals) 로만 판정되고
        // **extras 는 비교에 들어가지 않는다** — 건마다 requestCode 를 달리 주지 않으면
        // 두 번째 알림이 첫 번째의 scanId 를 그대로 물고 열린다.
        val open = PendingIntent.getActivity(
            context,
            scanId.toInt(),
            WarnActivity.scanIntent(context, scanId, riskLevel),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, if (danger) CHANNEL_DANGER else CHANNEL_WARNING)
            .setSmallIcon(if (danger) R.drawable.ic_notification else R.drawable.ic_notification_caution)
            // 알림창의 아이콘 원 색. 흰 알림면 위 #8E0000 9.77:1 / #C77F00 3.25:1 (DESIGN 3절 배지색 그대로).
            .setColor(if (danger) COLOR_DANGER else COLOR_CAUTION)
            .setContentTitle(title)
            .setContentText(text)
            // 접힌 상태에서 잘리면 펼쳐서 전부 본다. 여전히 두 줄이다(APP_WRITING ④).
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup(GROUP_SCAN)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            // IMPORTANCE 를 못 읽는 API 25 이하에서도 heads-up 이 뜨게 한다(minSdk 26 이지만 무해).
            .setPriority(if (danger) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            // 본문에 URL·서버 문장이 없으므로 잠금화면에서 가릴 것이 없다.
            // 가리면 정작 봐야 할 사람이 못 본다 — 이 알림의 유일한 목적이 "지금 열지 마세요"다.
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        val manager = NotificationManagerCompat.from(context)
        manager.notify(NOTIFICATION_TAG, scanId.toInt(), builder.build())
        manager.notify(NOTIFICATION_TAG, SUMMARY_ID, summary(anyDangerActive() || danger))
    }

    /**
     * 묶음의 머리. 알림이 한 건일 때는 시스템이 이걸 숨기고 자식만 보여준다.
     *
     * 조용하다(`setSilent`) — 자식이 이미 알렸으므로 요약이 한 번 더 울리면
     * 같은 사건으로 두 번 놀라게 된다. 탭하면 홈으로 가서 **목록 전체**를 본다.
     *
     * @param danger 묶음 안에 🔴이 하나라도 있는가. 있으면 머리도 🔴이다 — 위험 두 건이
     *   "확인이 필요한 문자"(🟡 말투)로 접혀 보이면 안 된다.
     */
    private fun summary(danger: Boolean) =
        NotificationCompat.Builder(context, if (danger) CHANNEL_DANGER else CHANNEL_WARNING)
            .setSmallIcon(if (danger) R.drawable.ic_notification else R.drawable.ic_notification_caution)
            .setColor(if (danger) COLOR_DANGER else COLOR_CAUTION)
            .setContentTitle(if (danger) "위험한 문자가 있어요" else "살펴볼 문자가 여러 건 있어요")
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    SUMMARY_ID,
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .setGroup(GROUP_SCAN)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

    /** 지금 떠 있는 우리 자식 알림 중 🔴 채널이 있는가. 요약의 채널·제목을 정할 때 쓴다. */
    private fun anyDangerActive(): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching {
            manager.activeNotifications.any {
                it.tag == NOTIFICATION_TAG && it.id != SUMMARY_ID &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && it.notification.channelId == CHANNEL_DANGER
            }
        }.getOrDefault(false)
    }

    private fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val CHANNEL_DANGER = "meomchit.danger"
        const val CHANNEL_WARNING = "meomchit.warning"
        private const val NOTIFICATION_TAG = "scan"
        private const val GROUP_SCAN = "meomchit.scan"
        /** 요약 알림의 고정 id. scanId 와 겹치지 않게 음수를 쓴다. */
        private const val SUMMARY_ID = -1
        private const val TAG = "Meomchit"
        /** DESIGN 3절 신호색. ui/theme 의 Color 는 Compose 타입이라 알림에는 ARGB int 로 둔다. 값은 같다. */
        private const val COLOR_DANGER = 0xFF8E0000.toInt()
        private const val COLOR_CAUTION = 0xFFC77F00.toInt()
    }
}
