package com.meomchit.sms

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.Telephony
import android.util.Log
import com.meomchit.ServiceLocator
import kotlinx.coroutines.launch

/**
 * 문자 앱의 보관함이 바뀌면 깨어나 [MmsInbox.drain] 을 부른다 — [MmsReceiver] 가 기다리다 놓아 준 문자를 위한 두 번째 계기.
 *
 * 도착 알림 리시버는 본문을 몇 초만 기다린다(오래 붙잡으면 그다음 문자의 배달이 밀린다). 내려받기가 그보다 늦으면
 * 그 문자는 앱을 열 때까지 검사되지 않았다(에뮬레이터 실측). 이 작업은 본문이 **실제로 보관함에 들어온 때** 깨어나므로
 * 늦게 온 문자도 그때 검사한다. 앱 프로세스가 죽어 있어도 시스템이 띄운다.
 *
 * 제때 경고하는 길은 아니다 — 언제 돌릴지는 시스템이 고른다. 화면이 꺼진 채 오래 둔 기기에서는 밀리고, 오래 쓰지 않은
 * 앱은 하루에 돌릴 수 있는 횟수가 적다(단문 문자가 와도 깨므로 그 횟수를 같이 쓴다). 그래서 리시버를 대신하지 않고 그 뒤를 받친다.
 *
 * 한 번 깨어나면 예약이 사라지므로 끝날 때마다 다시 건다. 재부팅 뒤에는 앱 프로세스가 처음 뜰 때
 * ([com.meomchit.ServiceLocator.init]) 다시 걸린다.
 */
class MmsWatchJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        // 보호자 휴대폰은 문자를 검사하지 않는다.
        if (com.meomchit.policy.AppRole.isGuardian) return false
        // 단문 문자가 오거나 읽음 표시가 바뀔 때도 깬다 — 그때마다 정보 로그를 남기지 않는다.
        Log.d(TAG, "보관함이 바뀌었다 — 검사하지 않은 장문 문자가 있는지 본다")
        ServiceLocator.scanScope.launch {
            try {
                ServiceLocator.mmsInbox.drain()
            } catch (t: Throwable) {
                Log.e(TAG, "보관함 확인 중 예외", t)
            } finally {
                // 일을 다 한 뒤에 같은 번호로 다시 건다(플랫폼이 정한 방법). 그러면 시스템이 지금 것을 끝난 것으로 치고,
                // 도는 동안 생긴 변경은 다음 작업으로 넘어간다. 끝냈다고 먼저 알린 뒤 "걸려 있나"를 물으면 아직 지워지지
                // 않은 이 작업이 보여 다시 걸지 않게 되고 감시가 끊긴다(에뮬레이터 실측).
                if (!schedule(applicationContext, replace = true)) jobFinished(params, false)
            }
        }
        return true
    }

    /** 시스템이 중간에 멈췄다. 하던 검사는 위에서 마저 끝나고 다시 걸린다 — 못 끝낸 문자는 표시가 그대로라 다음 계기에 다시 본다. */
    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val TAG = "Meomchit"
        private const val JOB_ID = 1301

        /**
         * 감시를 건다. [replace] 가 false 면 걸려 있지 않을 때만 건다 — 같은 번호로 다시 걸면 시스템이 **지금 깨어나고 있는
         * 작업을 취소한다.** 프로세스가 이 작업 때문에 뜬 경우 [com.meomchit.ServiceLocator.init] 의 호출이 바로 그 작업을
         * 지웠다(에뮬레이터 실측: "cancelled while waiting for bind").
         *
         * @return 걸려 있으면(이번에 걸었거나 이미 있었으면) true.
         */
        fun schedule(context: Context, replace: Boolean = false): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return false
            if (!replace && scheduler.getPendingJob(JOB_ID) != null) return true
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, MmsWatchJob::class.java))
                // 두 곳을 본다. 새 행은 `content://mms/inbox` 로 알려지지만, 그 뒤 행을 고치는 것은 `content://mms-sms/` 로만
                // 알려진다(에뮬레이터 실측. 플랫폼 소스로는 도착 알림 행 삭제도 그렇다) — 앞의 것만 보면 "행은 생겼는데 본문은
                // 아직"일 때 한 번 깨고 끝난다.
                .addTriggerContentUri(
                    JobInfo.TriggerContentUri(Telephony.Mms.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS)
                )
                .addTriggerContentUri(
                    JobInfo.TriggerContentUri(Telephony.MmsSms.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS)
                )
                // 문자 앱은 한 통을 넣으면서 여러 번 고친다(행 → 본문 → 발신자 → 알림 행 삭제). 잠잠해지면 한 번만 깬다.
                .setTriggerContentUpdateDelay(500)
                .setTriggerContentMaxDelay(2_000)
                .build()
            return runCatching { scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS }
                .onFailure { Log.w(TAG, "보관함 감시를 걸지 못했다: ${it.message}") }
                .getOrDefault(false)
        }
    }
}
