package com.meomchit.sms

import android.content.ContextWrapper
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * 장문 문자(LMS)·MMS — 문자 앱의 보관함에서 "아직 검사하지 않은 문자"를 빠짐없이, 한 번씩만 집는가.
 * 보관함과 표시 저장만 가짜로 바꾸고 [MmsInbox.drain] 의 순서·대기·표시 규칙은 그대로 돌린다.
 */
class MmsInboxTest {

    /** 문자 앱의 보관함. */
    private val stored = mutableListOf<MmsMessage>()
    private var mark: Long? = null
    private var readable = true
    private var broken = false

    private val scanned = mutableListOf<String>()
    private val senders = mutableListOf<String?>()
    private val budgets = mutableListOf<Long>()
    private var scanTakesMs = 0L
    private var failOn: String? = null

    private val inbox = object : MmsInbox(
        ContextWrapper(null),
        scan = { sender, body, _, budgetMs ->
            delay(scanTakesMs)
            if (body == failOn) throw IOException("이 문자만 실패")
            scanned += body
            senders += sender
            budgets += budgetMs
        },
        pollMs = 20,
        settleMs = 100,
    ) {
        override fun canRead() = readable
        override fun lastId() = mark
        override fun saveLastId(id: Long) { mark = id }
        override fun latestId(): Long? = stored.maxOfOrNull { it.id } ?: 0L
        override fun newerThan(id: Long): List<MmsMessage> {
            if (broken) throw SecurityException("Permission Denial: reading MmsProvider")
            return stored.filter { it.id > id }.sortedBy { it.id }
        }
    }

    private fun mms(id: Long, body: String = "장문 문자 $id https://example.com/$id", sender: String? = "01012345678") =
        MmsMessage(id, sender = sender, body = body, receivedAt = 0L)

    /** 이미 검사를 끝낸 문자가 보관함에 있는 상태 — 표시가 그 문자에 있다. */
    private fun alreadyScanned(id: Long) {
        stored += mms(id)
        mark = id
    }

    /** 문자 앱이 같은 행에 본문·발신자를 뒤이어 붙인다. */
    private fun rewrite(m: MmsMessage) {
        stored[stored.indexOfFirst { it.id == m.id }] = m
    }

    @Test fun `처음에는 표시만 잡고, 그 전에 온 문자는 검사하지 않는다`() = runBlocking {
        stored += mms(218)
        stored += mms(220)
        assertEquals(0, inbox.drain())
        assertEquals(220L, mark)

        stored += mms(222, "새 문자 https://example.com/new")
        assertEquals(1, inbox.drain())
        assertEquals(listOf("새 문자 https://example.com/new"), scanned)
        assertEquals(222L, mark)

        // 같은 문자를 두 번 검사하지 않는다.
        assertEquals(0, inbox.drain())
        assertEquals(1, scanned.size)
    }

    @Test fun `도착 알림 뒤에 보관함에 들어온 문자를 기다렸다가 검사하고, 기다린 만큼 줄어든 예산을 넘긴다`() = runBlocking {
        alreadyScanned(220)
        launch { delay(60); stored += mms(222) }
        assertEquals(1, inbox.drain(waitMs = 2_000, budgetMs = 3_000))
        assertEquals(222L, mark)
        assertTrue("예산 ${budgets.single()}", budgets.single() in 1..2_940)
    }

    @Test fun `행이 보인 직후에는 넘기지 않는다 — 본문과 발신자가 붙은 뒤의 내용으로 검사한다`() = runBlocking {
        alreadyScanned(220)
        // 문자 앱은 행을 먼저 넣고 본문·발신자를 뒤이어 붙인다. 그 사이에 읽으면 글자 없는 문자로 보인다.
        stored += mms(222, body = "", sender = null)
        launch { delay(40); rewrite(mms(222, "본문 https://example.com/x")) }
        assertEquals(1, inbox.drain(waitMs = 2_000))
        assertEquals(listOf("본문 https://example.com/x"), scanned)
        assertEquals(listOf<String?>("01012345678"), senders)
    }

    @Test fun `발신자만 늦게 붙어도 붙은 뒤에 검사한다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222, sender = null)
        launch { delay(40); rewrite(mms(222)) }
        assertEquals(1, inbox.drain(waitMs = 2_000))
        assertEquals(listOf<String?>("01012345678"), senders)
    }

    @Test fun `기다릴 시간이 없는 호출도 덜 써진 행이 정리될 때까지는 본다`() = runBlocking {
        alreadyScanned(220)
        // 보관함 감시 작업·앱 열기는 기다리지 않고 부른다. 그때 마침 쓰는 중인 행을 놓으면 다시 볼 계기가 없을 수 있다.
        stored += mms(222, body = "", sender = null)
        launch { delay(40); rewrite(mms(222, "본문 https://example.com/x")) }
        assertEquals(1, inbox.drain())
        assertEquals(listOf("본문 https://example.com/x"), scanned)
        assertEquals(222L, mark)
    }

    @Test fun `끝내 글자가 없으면 사진만 든 문자다 — 검사하지 않고 넘기며, 대기 시간 끝까지 붙잡지 않는다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222, body = "")
        // 남은 대기 시간 동안 리시버를 붙잡으면 그다음 문자의 배달만 밀린다.
        assertNotNull(withTimeoutOrNull(1_000) { assertEquals(0, inbox.drain(waitMs = 5_000)) })
        assertEquals(222L, mark)
        assertTrue(scanned.isEmpty())
    }

    @Test fun `끝내 발신자가 없으면 없는 채로 검사한다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222, sender = null)
        assertEquals(1, inbox.drain(waitMs = 2_000))
        assertEquals(listOf<String?>(null), senders)
        assertEquals(222L, mark)
    }

    @Test fun `기다려도 본문이 안 오면 표시를 그대로 두고, 다음 계기에 검사한다`() = runBlocking {
        alreadyScanned(220)
        assertEquals(0, inbox.drain(waitMs = 60))
        assertEquals(220L, mark)

        // 내려받기가 늦게 끝났다. 보관함이 바뀔 때나 앱을 열 때(기다림 없이) 검사된다.
        stored += mms(222)
        assertEquals(1, inbox.drain())
        assertEquals(222L, mark)
    }

    @Test fun `검사가 한도에 걸려 끊기면 표시를 올리지 않아 다음에 다시 검사한다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222)
        scanTakesMs = 2_000
        assertNull(withTimeoutOrNull(200) { inbox.drain() })
        assertEquals(220L, mark)

        scanTakesMs = 0
        assertEquals(1, inbox.drain())
        assertEquals(222L, mark)
    }

    @Test fun `밀린 문자만 검사하고 끝내지 않는다 — 이번 알림의 문자가 들어올 때까지 본다`() = runBlocking {
        alreadyScanned(220)
        // 지난번에 내려받기가 늦어 못 본 문자가 보관함에 있고, 이번 알림의 문자는 아직 내려받는 중이다.
        stored += mms(222, "밀린 문자 https://example.com/old")
        launch { delay(120); stored += mms(224, "새 문자 https://example.com/new") }
        assertEquals(2, inbox.drain(waitMs = 2_000))
        assertEquals(listOf("밀린 문자 https://example.com/old", "새 문자 https://example.com/new"), scanned)
        assertEquals(224L, mark)
    }

    @Test fun `처음 볼 때 이미 있어도 방금 받은 문자면 기다리던 문자다 — 대기 시간 끝까지 붙잡지 않는다`() = runBlocking {
        alreadyScanned(220)
        // 리시버가 늦게 불려(앞선 다른 앱이 붙잡았거나 프로세스가 늦게 떠서) 본문이 이미 들어와 있는 경우.
        stored += mms(222).copy(receivedAt = System.currentTimeMillis())
        assertNotNull(withTimeoutOrNull(1_000) { assertEquals(1, inbox.drain(waitMs = 5_000)) })
        assertEquals(222L, mark)
    }

    @Test fun `다른 검사가 오래 걸리면 리시버는 잠깐만 기다리고 놓는다 — 그 문자는 한 번만 검사된다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222)
        scanTakesMs = 400 // 앱을 열 때의 검사가 느린 서버를 기다리는 중
        val slow = async { inbox.drain() }
        delay(50)
        assertNotNull(withTimeoutOrNull(300) { assertEquals(0, inbox.drain(waitMs = 5_000, budgetMs = 8_000, lockWaitMs = 100)) })
        assertEquals(1, slow.await())
        assertEquals(1, scanned.size)
    }

    @Test fun `덜 써진 행 뒤에 다 써진 행이 있어도 건너뛰지 않는다 — 표시가 덜 써진 행을 넘어가면 그 문자를 영영 놓친다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222, body = "", sender = null)
        stored += mms(224, "뒤에 온 문자 https://example.com/next")
        launch { delay(40); rewrite(mms(222, "늦게 써진 문자 https://example.com/slow")) }
        assertEquals(2, inbox.drain())
        assertEquals(listOf("늦게 써진 문자 https://example.com/slow", "뒤에 온 문자 https://example.com/next"), scanned)
        assertEquals(224L, mark)
    }

    @Test fun `표시는 한 통을 검사할 때마다 올린다 — 둘째에서 끊겨도 첫째를 다시 검사하지 않는다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222, "첫째 https://example.com/1")
        stored += mms(224, "둘째 https://example.com/2")
        scanTakesMs = 150
        assertNull(withTimeoutOrNull(250) { inbox.drain() })
        assertEquals(222L, mark)

        scanTakesMs = 0
        assertEquals(1, inbox.drain())
        assertEquals(listOf("첫째 https://example.com/1", "둘째 https://example.com/2"), scanned)
    }

    @Test fun `한 통의 검사가 실패해도 그 뒤의 문자를 막지 않는다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222, "터지는 문자")
        stored += mms(224, "다음 문자 https://example.com/next")
        failOn = "터지는 문자"
        inbox.drain()
        assertEquals(listOf("다음 문자 https://example.com/next"), scanned)
        assertEquals(224L, mark)
    }

    @Test fun `두 계기가 겹쳐도 같은 문자를 한 번만 검사한다`() = runBlocking {
        alreadyScanned(220)
        scanTakesMs = 50
        launch { delay(40); stored += mms(222) }
        val first = async { inbox.drain(waitMs = 2_000) }
        val second = async { inbox.drain(waitMs = 300) }
        assertEquals(1, first.await() + second.await())
        assertEquals(1, scanned.size)
    }

    @Test fun `읽기 권한이 없으면 기다리지도, 표시를 잡지도 않는다`() = runBlocking {
        readable = false
        stored += mms(222)
        assertNotNull(withTimeoutOrNull(500) { assertEquals(0, inbox.drain(waitMs = 5_000)) })
        assertNull(mark)
    }

    @Test fun `보관함 조회가 실패해도 부른 쪽을 터뜨리지 않고, 표시를 그대로 둬 다음에 다시 본다`() = runBlocking {
        alreadyScanned(220)
        stored += mms(222)
        broken = true
        assertEquals(0, inbox.drain(waitMs = 1_000))
        assertEquals(220L, mark)

        broken = false
        assertEquals(1, inbox.drain())
        assertEquals(222L, mark)
    }

    @Test fun `보관함의 번호가 표시보다 작아졌으면 표시를 내린다 — 새 문자가 다시 검사된다`() = runBlocking {
        // 문자 DB 가 새로 만들어져 번호가 처음부터 다시 시작했다. 표시가 옛 값이면 번호가 그 값을 넘을 때까지 아무것도 안 잡힌다.
        mark = 5_000
        stored += mms(3)
        assertEquals(0, inbox.drain())
        assertEquals(3L, mark)

        stored += mms(4)
        assertEquals(1, inbox.drain())
        assertEquals(4L, mark)
    }
}
