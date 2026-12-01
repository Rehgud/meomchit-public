package com.meomchit.analysis

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.meomchit.analysis.model.RiskLevel
import com.meomchit.history.ScanDao
import com.meomchit.history.ScanEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * ④(b) — **링크를 눌렀을 때** ③의 판정을 되찾는다.
 *
 * ④(a)까지 S3 의 입구는 알림뿐이었다. 문자에서 🔴 판정을 받은 링크라도 눌러 보면 그냥 브라우저가
 * 열렸다 — 막히는 건 보호자가 차단한 도메인(정책 캐시)뿐이었다. 시연에서 "위험한 링크가 왔어요"
 * 알림을 보고도 문자 앱에서 링크를 누르면 경고 없이 열리는 구멍이다.
 *
 * ## 왜 메모리 캐시가 아니라 Room 을 직접 읽나
 *
 * 문자는 앱이 죽어 있을 때 온다(정적 리시버). 그 다음 링크 탭으로 프로세스가 새로 뜨면 메모리
 * 캐시는 비어 있고, 백그라운드 적재가 끝나기 전에 탭이 먼저 들어온다 — 그 경쟁에서 지면
 * 링크가 그냥 통과한다. 그래서 탭 시점에 **행 하나를 IO 스레드에서 읽고 메인이 잠깐 기다린다.**
 * Room 의 메인스레드 검사는 쿼리를 실행하는 스레드(IO)에만 걸리므로 위반이 아니다.
 * 콜드스타트 DB 열기까지 포함해 수십 ms 이고, [LOOKUP_BUDGET_MS] 를 넘기면 **통과(fail-open)** 다 —
 * 트램폴린의 제1 원칙은 "절대 죽지 않는다"이고, 판정을 못 받은 것이 사용자를 가둘 이유는 못 된다.
 *
 * ## 한 번 열기로 했으면 10분은 다시 묻지 않는다 (🟡만)
 *
 * S3 🟡에서 "그래도 열기"를 누르면 브라우저로 넘어가는데, 그 페이지에서 돌아와 같은 링크를
 * 다시 누를 때마다 🟡이 또 뜨면 사용자는 앱을 지운다(오탐 시 갇히는 것과 같은 결과).
 * 🔴는 매번 묻는다 — 그 마찰이 이 제품의 목적이다.
 */
object LinkVerdicts {

    /** 탭 시점 조회 예산. 넘기면 통과. */
    private const val LOOKUP_BUDGET_MS = 300L

    /** 이보다 오래된 판정은 탭에 쓰지 않는다. 주소가 그새 바뀌었을 수 있다. */
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    /** 🟡 "그래도 열기" 뒤 다시 묻지 않는 시간. */
    private const val ALLOW_MS = 10L * 60 * 1000

    private val allowedUntil = ConcurrentHashMap<String, Long>()

    /** 이 호스트로 온 가장 최근 판정. 없거나, 오래됐거나, 제때 못 읽으면 null. */
    fun lookup(dao: ScanDao, url: Uri): ScanEntity? {
        val host = OnDeviceHeuristic.hostOf(url.toString()) ?: return null
        val since = System.currentTimeMillis() - MAX_AGE_MS
        return runCatching {
            runBlocking {
                withTimeoutOrNull(LOOKUP_BUDGET_MS) {
                    withContext(Dispatchers.IO) { dao.latestByHost(host, since) }
                }
            }
        }.onFailure { Log.w(TAG, "판정 조회 실패 — 통과시킨다: ${it.message}") }.getOrNull()
    }

    /** S3 🟡에서 "그래도 열기"를 눌렀다. 같은 호스트는 잠시 다시 묻지 않는다. */
    fun allow(url: String?) {
        val host = url?.let(OnDeviceHeuristic::hostOf) ?: return
        allowedUntil[host] = SystemClock.elapsedRealtime() + ALLOW_MS
    }

    fun isAllowed(url: Uri): Boolean {
        val host = OnDeviceHeuristic.hostOf(url.toString()) ?: return false
        val until = allowedUntil[host] ?: return false
        if (SystemClock.elapsedRealtime() > until) {
            allowedUntil.remove(host)
            return false
        }
        return true
    }

    fun riskOf(e: ScanEntity): RiskLevel = runCatching { RiskLevel.valueOf(e.riskLevel) }.getOrDefault(RiskLevel.SAFE)

    private const val TAG = "Meomchit"
}
