package com.meomchit.sms

import android.Manifest
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import androidx.core.content.PermissionChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex

/** 보관함에서 읽은 장문 문자 한 통. [body] 는 글자 조각을 이어 붙인 것 — 사진만 든 문자면 비어 있다. */
data class MmsMessage(val id: Long, val sender: String?, val body: String, val receivedAt: Long)

/**
 * 장문 문자(LMS)·MMS 를 **문자 앱의 보관함에서 읽어** 검사에 넘긴다.
 *
 * ## 왜 보관함에서 읽나
 *
 * 한국 통신사는 80바이트(한글 40자)를 넘는 문자를 LMS 로 보내고, LMS 는 MMS 로 온다. MMS 는 `SMS_RECEIVED` 를
 * 내지 않는다 — 통신사는 "받을 문자가 있다"는 알림(WAP push)만 보내고, 본문은 **기본 문자 앱**이 통신사 서버에서
 * 내려받아 보관함(`content://mms`)에 넣는다. 그래서 [SmsReceiver] 만으로는 장문 문자가 검사 없이 지나갔다
 * (2026-10-13 폴드 실측: 104바이트 문자 세 통이 `SMS_RECEIVED` 없이 `content://mms/inbox` 에 들어왔고,
 * 그 링크는 `PASS … scan=없음` 으로 열렸다).
 *
 * 본문을 우리가 따로 내려받지 않는다. 같은 문자를 두 앱이 받아 가면 문자 앱의 내려받기가 실패할 수 있다 —
 * 검사 앱이 문자를 못 받게 만드는 것은 놓치는 것보다 나쁘다. 본문은 문자 앱이 넣어 둔 것을 `READ_SMS` 로 읽는다.
 *
 * ## 볼 때가 됐다는 것은 세 곳에서 온다 — 셋 다 [drain] 하나를 부른다
 *
 * - [MmsReceiver]: 통신사의 도착 알림. 가장 빠르고 화면이 꺼져 있어도 온다. 본문이 들어올 때까지 잠깐 기다린다.
 * - [MmsWatchJob]: 보관함이 실제로 바뀌었을 때. 내려받기가 늦어 리시버가 기다리다 만 문자를 여기서 잡는다.
 * - 홈 화면에 돌아올 때: 위 둘이 다 못 본 것을 따라잡고, 권한을 방금 받았으면 어디서부터 볼지를 잡는다.
 *
 * ## 어디까지 검사했는지를 `_id` 하나로 기억한다
 *
 * 보관함의 `_id` 는 늘기만 한다. "마지막으로 처리한 `_id` 보다 큰, 다 받은 문자(`m_type=132`)"가 새 문자다.
 * 계기가 겹쳐도 같은 문자를 두 번 검사하지 않고([lock]), 이번에 못 본 문자는 표시가 그대로라 다음 계기에 검사된다.
 * 처음에는 지금 있는 가장 큰 `_id` 를 표시로 잡는다 — 권한을 받기 전에 온 문자까지 검사해 알림을 쏟아내지 않는다.
 * 처음 한 번뿐이다: 표시가 이미 있으면, 권한이 빠져 있던 동안 온 문자도(하루 안의 것은) 다음에 볼 때 검사한다.
 *
 * 표시는 **검사가 끝난 뒤에** 올린다. 검사 도중 리시버 한도에 걸리거나 프로세스가 죽으면 그 문자는 다음에 다시
 * 검사된다(놓치는 것보다 한 번 더 보는 쪽이 낫다).
 *
 * ## 행이 보인다고 다 써진 것이 아니다
 *
 * 문자 앱은 한 통을 여러 번에 나눠 넣는다: 행 → 본문 조각 연결 → 발신자(한 트랜잭션이 아니다). 행이 보이자마자 읽으면
 * 본문이 비어 있거나 발신자가 없다. 그대로 "글자 없는 문자"로 넘기고 표시를 올리면 그 문자는 영영 검사되지 않는다.
 * 그래서 본문이나 발신자가 빠진 행은 처음 본 때부터 [settleMs] 동안은 넘기지 않고 다시 본다(그동안은 기다릴 시간이
 * 없는 호출도 끝내지 않는다). 그 뒤에도 그대로면 정말 그런 문자다(사진만 든 MMS · 발신 번호가 없는 문자).
 *
 * ## 알려진 한계
 *
 * - 문자 앱이 본문을 넣기 전에는 볼 것이 없다. 문자 앱의 "MMS 자동 수신"이 꺼져 있으면 사용자가 내려받을 때 검사된다.
 * - 제목(`sub`)은 읽지 않는다. 링크는 본문에 온다고 본다.
 * - 본문을 `text` 열이 아니라 파일로 두는 문자 앱이면 글자 없는 문자로 보인다(삼성 메시지·AOSP 계열은 `text` 열에 둔다).
 * - 링크는 단문과 같이 한 통에 셋까지만 검사한다([SmsUrlExtractor.MAX_URLS_PER_SMS]) — 장문은 링크가 더 많을 수 있다.
 * - RCS(채팅+)와 스팸함으로 분류된 문자는 이 보관함에 오지 않는다. 채팅+ 는 알림 접근 방식이 필요하다(별도 작업).
 *
 * `open` 인 이유는 [com.meomchit.notify.ScanNotifier] 와 같다 — 단위 테스트가 보관함·저장소만 가짜로 바꿔 돌린다.
 */
open class MmsInbox(
    private val context: Context,
    /** 읽은 문자를 넘길 곳([com.meomchit.analysis.ScanPipeline.onMessage]). 마지막 인자는 서버를 기다릴 수 있는 시간(ms). */
    private val scan: suspend (sender: String?, body: String, receivedAt: Long, budgetMs: Long) -> Unit,
    /** 기다리는 동안 보관함을 다시 보는 간격. */
    private val pollMs: Long = 300L,
    /** 본문이나 발신자가 빠진 행을 "아직 쓰는 중"으로 보고 넘기지 않는 시간. */
    private val settleMs: Long = 2_000L,
) {
    private val lock = Mutex()

    /** 덜 써진 것처럼 보이는 행을 처음 본 때(`System.nanoTime`). [lock] 안에서만 만진다. */
    private val firstSeenAt = HashMap<Long, Long>()

    /**
     * 아직 검사하지 않은 장문 문자를 보관함에서 꺼내 검사한다.
     *
     * @param waitMs 새 문자가 보관함에 들어오기를 기다릴 시간. 0 이면 지금 있는 것만 본다.
     * @param budgetMs 이 호출 전체에 주어진 시간. 기다린 만큼 줄여서 검사에 넘긴다 — 리시버 한도 안에서 불릴 때 쓴다.
     * @param lockWaitMs 다른 계기의 검사가 끝나기를 기다릴 시간. 리시버만 짧게 준다: 앱을 열 때나 보관함 감시가 느린 서버로
     *   밀린 문자를 검사하는 중이면, 그것을 기다리느라 도착 알림을 붙잡고 있어 봐야 그다음 문자의 배달만 밀린다.
     *   놓고 나오면 지금 검사 중인 쪽이 끝난 뒤 보관함 감시가 새 문자를 잡는다.
     * @return 검사에 넘긴 문자 수.
     */
    suspend fun drain(waitMs: Long = 0L, budgetMs: Long = Long.MAX_VALUE, lockWaitMs: Long = Long.MAX_VALUE): Int {
        // 앞선 호출을 기다린 시간도 센다 — 리시버의 시계는 그동안에도 간다.
        val started = System.nanoTime()
        fun elapsedMs() = (System.nanoTime() - started) / 1_000_000
        if (lockWaitMs == Long.MAX_VALUE) {
            lock.lock()
        } else {
            // withTimeout 안에서 lock() 을 부르지 않는다 — 시간 초과와 잠금 성공이 겹치면 잠근 채로 null 이 돌아와 영영 안 풀린다.
            while (!lock.tryLock()) {
                if (elapsedMs() >= lockWaitMs) {
                    Log.w(TAG, "다른 장문 문자를 검사하는 중이다 — 이번 것은 보관함이 바뀔 때 본다")
                    return 0
                }
                delay(LOCK_POLL_MS)
            }
        }
        try {
            return drainLocked(waitMs, budgetMs, ::elapsedMs)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // 보관함 조회는 남의 provider 다 — 권한이 그사이 빠졌거나(SecurityException) 기기마다 다른 열 때문에 실패할 수 있다.
            // 세 계기 어디서 불렸든 조용히 삼켜지지 않게 여기서 남긴다. 표시는 그대로라 다음 계기에 다시 본다.
            Log.w(TAG, "문자 보관함을 읽다가 실패했다 — 다음 계기에 다시 본다", t)
            return 0
        } finally {
            lock.unlock()
        }
    }

    private suspend fun drainLocked(waitMs: Long, budgetMs: Long, elapsedMs: () -> Long): Int {
        if (!canRead()) {
            Log.w(TAG, "장문 문자를 읽을 권한(READ_SMS)이 없다 — 건너뛴다")
            return 0
        }
        val top = latestId() ?: run {
            Log.w(TAG, "문자 보관함을 읽지 못했다 — 건너뛴다")
            return 0
        }
        var last = lastId() ?: top.also {
            saveLastId(it)
            Log.i(TAG, "장문 문자 검사를 시작한다 — 지금까지 받은 것(id=$it 까지)은 검사하지 않는다")
        }
        // 보관함의 번호가 표시보다 작아졌다 = 문자 DB 가 새로 만들어졌다(초기화·기기 이전). 그대로 두면 새 문자의 번호가
        // 옛 표시를 넘을 때까지 아무것도 검사하지 않는다 — 조용히 죽은 상태다. (최근 문자를 지운 것뿐이어도 해가 없다.)
        if (top < last) {
            last = top
            saveLastId(last)
        }
        var scanned = 0
        var seenAny = false
        var caught = false
        var look = 0
        while (true) {
            val rows = newerThan(last)
            firstSeenAt.keys.retainAll(rows.mapTo(HashSet()) { it.id })
            var handled = 0
            var unsettled = false
            for (m in rows) {
                if (m.body.isBlank() || m.sender == null) {
                    val since = firstSeenAt.getOrPut(m.id) { System.nanoTime() }
                    // 아직 쓰는 중일 수 있다. 표시를 그대로 두고 다시 본다 — 그 뒤의 행도 순서를 지켜 기다린다.
                    if ((System.nanoTime() - since) / 1_000_000 < settleMs) {
                        unsettled = true
                        break
                    }
                }
                // 기다리던 문자인가: 기다리는 동안 새로 들어왔거나, 처음 볼 때 이미 있었어도 방금 받은 것이면 그렇다.
                // 리시버가 늦게 불리는 기기에서는 처음 볼 때 이미 들어와 있다 — 그것을 밀린 문자로 치면 장문마다 끝까지 붙잡는다.
                if (look > 0 || System.currentTimeMillis() - m.receivedAt < FRESH_MS) caught = true
                // 덜 써진 채로 본 적이 있으면 그 시간도 남긴다 — 문자 앱이 본문·발신자를 얼마나 뒤에 붙이는지가 기기마다 다르다.
                val late = firstSeenAt.remove(m.id)?.let { " 본문·발신자가 붙기까지=${(System.nanoTime() - it) / 1_000_000}ms" }.orEmpty()
                if (m.body.isBlank()) {
                    Log.i(TAG, "장문 문자 id=${m.id} 글자 없음 — 검사하지 않는다$late")
                } else {
                    Log.i(TAG, "장문 문자 읽음 id=${m.id} 길이=${m.body.length} 대기=${elapsedMs()}ms$late")
                    try {
                        scan(m.sender, m.body, m.receivedAt, budgetMs - elapsedMs())
                    } catch (c: CancellationException) {
                        throw c // 표시를 올리지 않는다 — 다음에 다시 검사한다.
                    } catch (t: Throwable) {
                        // 한 통이 계속 실패한다고 그 뒤의 문자를 전부 막을 수는 없다.
                        Log.e(TAG, "장문 문자 id=${m.id} 검사 실패 — 다음 문자로 넘어간다", t)
                    }
                    scanned++
                }
                last = m.id
                saveLastId(last)
                handled++
            }
            if (handled > 0) seenAny = true
            // 끝내는 때: 기다리던 문자를 처리했거나(글자 없는 문자여도) 기다릴 시간이 다 됐을 때. 전에 밀린 문자만 처리하고
            // 끝내면 이번 알림의 문자를 놓친다. 오래 붙잡지 않는 것도 중요하다 — 도착 알림은 순서 있는 브로드캐스트라
            // 우리가 끝낼 때까지 그다음 문자의 배달이 밀린다.
            // 덜 써진 행을 보고 있으면 기다릴 시간이 없는 호출이어도 그 행이 정리될 때까지는(길어야 settleMs) 본다 —
            // 여기서 놓으면 보관함이 다시 바뀌거나 앱을 열 때까지 아무도 그 행을 다시 보지 않는다.
            if (!unsettled && (caught || elapsedMs() >= waitMs)) break
            look++
            delay(pollMs)
        }
        if (!seenAny && waitMs > 0) {
            Log.w(TAG, "장문 문자 본문이 ${waitMs}ms 안에 보관함에 오지 않았다 — 보관함이 바뀔 때나 앱을 열 때 다시 본다")
        }
        return scanned
    }

    /**
     * 권한과 **앱옵** 둘 다 본다. 권한은 승인됐는데 앱옵이 아직 꺼져 있으면 조회가 예외 없이 빈 결과를 준다 — 그것을
     * "보관함이 비었다"로 읽으면 표시를 0으로 잡게 되고, 다음 호출이 하루치 문자를 한꺼번에 검사한다.
     */
    protected open fun canRead(): Boolean =
        PermissionChecker.checkSelfPermission(context, Manifest.permission.READ_SMS) == PermissionChecker.PERMISSION_GRANTED

    /** 마지막으로 처리한 `_id`. 한 번도 본 적 없으면 null. */
    protected open fun lastId(): Long? = prefs().takeIf { it.contains(KEY_LAST_ID) }?.getLong(KEY_LAST_ID, 0L)

    protected open fun saveLastId(id: Long) {
        prefs().edit().putLong(KEY_LAST_ID, id).apply()
    }

    /** 받은 문자 보관함에서 가장 큰 `_id`. 비어 있으면 0, 읽지 못했으면 null. */
    protected open fun latestId(): Long? =
        context.contentResolver.query(
            Telephony.Mms.Inbox.CONTENT_URI, arrayOf(Telephony.Mms._ID), null, null, "${Telephony.Mms._ID} DESC",
        )?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    /**
     * `_id` 가 [id] 보다 큰, **다 받은** 문자들. 오래된 것부터.
     *
     * 하루 넘게 지난 문자는 돌려주지 않는다 — 앱이 오래 꺼져 있다 켜졌을 때나 문자가 백업에서 복원됐을 때 옛 문자 수십 통을
     * 한꺼번에 서버에 묻고 며칠 전 문자의 경고를 쏟아내지 않기 위해서다. `date` 는 SMS 와 달리 **초** 단위다.
     */
    protected open fun newerThan(id: Long): List<MmsMessage> {
        val since = System.currentTimeMillis() / 1000 - MAX_AGE_SEC
        val rows = ArrayList<Pair<Long, Long>>()
        context.contentResolver.query(
            Telephony.Mms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE),
            "${Telephony.Mms._ID} > ? AND ${Telephony.Mms.MESSAGE_TYPE} = $RETRIEVE_CONF AND ${Telephony.Mms.DATE} >= ?",
            arrayOf(id.toString(), since.toString()),
            "${Telephony.Mms._ID} ASC",
        )?.use { c -> while (c.moveToNext()) rows += c.getLong(0) to c.getLong(1) }
        return rows.map { (mmsId, dateSec) -> MmsMessage(mmsId, senderOf(mmsId), textOf(mmsId), dateSec * 1000) }
    }

    /**
     * 글자 조각(`text/plain`)을 순서대로 이어 붙인다. 문자 앱이 이미 글자로 풀어 `text` 열에 넣어 둔다 — 다시 풀지 않는다.
     * SMS 조각과 달리 줄을 바꿔 붙인다: 여기 조각은 잘린 한 문장이 아니라 따로 쓴 글 덩어리다.
     */
    private fun textOf(mmsId: Long): String {
        val texts = ArrayList<String>()
        context.contentResolver.query(
            Uri.parse("content://mms/$mmsId/part"),
            arrayOf(Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.TEXT),
            null,
            null,
            "${Telephony.Mms.Part.SEQ} ASC, ${Telephony.Mms.Part._ID} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(0)?.startsWith("text/plain", ignoreCase = true) != true) continue
                c.getString(1)?.let { texts += it }
            }
        }
        return texts.joinToString("\n")
    }

    /** 보낸 사람(주소 종류 `From`). 번호를 숨긴 문자는 번호 대신 `insert-address-token` 이 들어 있다 — 없는 것으로 친다. */
    private fun senderOf(mmsId: Long): String? =
        context.contentResolver.query(
            Uri.parse("content://mms/$mmsId/addr"),
            arrayOf(Telephony.Mms.Addr.ADDRESS),
            "${Telephony.Mms.Addr.TYPE} = $FROM",
            null,
            null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?.takeUnless { it.isBlank() || it == "insert-address-token" }

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private companion object {
        const val TAG = "Meomchit"
        const val PREFS = "meomchit.mms"
        const val KEY_LAST_ID = "lastId"

        /** MMS 규격의 메시지 종류 `m-retrieve-conf` — 내려받기가 끝난 문자. (받을 것이 있다는 알림은 130.) */
        const val RETRIEVE_CONF = 132

        /** MMS 규격의 주소 종류 `From`. */
        const val FROM = 137

        const val MAX_AGE_SEC = 24L * 60 * 60

        /** 받은 지 이보다 얼마 안 된 행은 "방금 받은 문자"로 본다. `date` 가 초 단위라 넉넉히 둔다. */
        const val FRESH_MS = 10_000L

        const val LOCK_POLL_MS = 50L
    }
}
