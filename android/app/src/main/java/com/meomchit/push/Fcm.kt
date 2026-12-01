package com.meomchit.push

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.meomchit.ServiceLocator
import com.meomchit.network.NetworkModule
import com.meomchit.network.dto.FcmTokenRequest
import com.meomchit.policy.AppRole
import com.meomchit.policy.Role
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private const val TAG = "MeomchitPush"

/**
 * ⑧ FCM 입구. 서버1은 **data 메시지만** 보낸다(notifications.py `messaging.Message(data=…)`, DANGER 는 high).
 * notification 필드가 없으니 앱이 백그라운드·종료 상태여도 시스템 트레이가 아니라 여기로 온다.
 * 저장·표시·시간 예산·실패 처리는 전부 [PushInbox] 가 한다 — adb 리시버·개발용 띠와 같은 입구다.
 */
class FcmService : FirebaseMessagingService() {

    // 이미 FCM 워커 스레드다. 반환하는 순간 FCM 이 잡고 있던 wakelock 이 풀리므로 끝까지 기다린다(PushInbox 문서).
    override fun onMessageReceived(message: RemoteMessage) = runBlocking {
        ServiceLocator.pushInbox.handleWithinBudget(message.data, via = "fcm")
    }

    override fun onNewToken(token: String) = FcmToken.sync(applicationContext, "onNewToken")
}

/**
 * 이 휴대폰의 FCM 토큰을 서버1에 등록한다(계약 2-1). 홈이 보일 때(MainActivity.onResume)·역할 선택·토큰 갱신 때 부른다.
 *
 * - 넘겨받은 토큰을 쓰지 않고 **매번 지금 토큰을 다시 읽고**, [lock] 으로 한 줄로 세운다.
 *   늦게 끝난 옛 요청이 새 토큰을 덮어쓰지 못한다(서버1 FCM_REGISTRATION 5절 3).
 * - **409 `TOKEN_IN_USE`(이 토큰은 다른 기기 ID 것)면 토큰을 새로 받아 한 번 더 보낸다.** 토큰은 설치당 하나라 한 휴대폰에서
 *   역할을 바꾸면 옛 역할 ID 에 묶인 토큰을 새 ID 로 보내게 되고, 그대로 두면 그 휴대폰은 알림을 영영 못 받는다. 역할 전환 때
 *   미리 지우던 방식은 지우기가 실패하면(오프라인) 다시 시도할 길이 없었다(2026-09-27 코드리뷰) — 거절당한 그 자리에서 푼다.
 *   409 `ROLE_MISMATCH`(서버에 이 ID 가 다른 역할로 사전 등록됨)는 토큰을 바꿔도 같은 409 라 바꾸지 않는다([rotateOnConflict]).
 * - **일시적 실패만** 몇 번 더 시도한다(서버1이 앱보다 늦게 뜬 시연 준비, GMS 가 아직 안 뜬 첫 실행 — 홈을 다시 열기 전에
 *   온 위험 알림은 서버가 소급 발송하지 않는다). 403 같은 서버 거절은 다시 보내도 같으니 재시도하지 않는다.
 * - 역할을 고르기 전(S1)에는 보내지 않는다. 토큰 값은 로그에 남기지 않는다.
 */
object FcmToken {

    private val lock = Mutex()

    /** 재시도 사슬은 하나만 — 새 sync 가 오면 앞의 대기 중인 재시도는 버린다(그때의 토큰을 다시 읽으므로 잃는 게 없다). */
    @Volatile private var retry: Job? = null

    fun sync(context: Context, reason: String) = sync(context.applicationContext, reason, attempt = 0)

    private fun sync(app: Context, reason: String, attempt: Int) {
        if (FirebaseApp.getApps(app).isEmpty()) {
            Log.w(TAG, "google-services.json 없이 빌드됨 — FCM 토큰 등록을 건너뛴다")
            return
        }
        retry?.cancel()
        ServiceLocator.scanScope.launch {
            lock.withLock {
                val role = AppRole.current ?: return@withLock
                runCatching {
                    try {
                        register(role)
                    } catch (e: HttpException) {
                        if (e.code() != 409) throw e
                        val (code, message) = conflictOf(e.response()?.errorBody()?.string())
                        if (!rotateOnConflict(code, reason)) {
                            // 서버 문구에는 토큰이 없다(서버1 문서 4절) — 운영자가 이 줄로 서버1 기기 등록을 고친다.
                            Log.w(TAG, "FCM 토큰 등록 409(${code ?: "코드 없음"}, $reason) — 토큰을 바꾸지 않는다: $message")
                            throw e
                        }
                        Log.i(TAG, "FCM 토큰이 다른 기기 ID 에 묶여 있다(409 ${code ?: "코드 없음"}) — 새 토큰으로 한 번 더")
                        Tasks.await(FirebaseMessaging.getInstance().deleteToken(), TIMEOUT_S, TimeUnit.SECONDS)
                        try {
                            register(role)
                        } catch (again: HttpException) {
                            // 새 토큰도 거절이면 서버 등록 문제다. 서버 오류 문구에는 토큰이 없다(서버1 문서 4절).
                            Log.w(TAG, "새 토큰도 거절(${again.code()}) — 서버1 기기 등록 확인: ${again.response()?.errorBody()?.string()}")
                            throw again
                        }
                    }
                }
                    .onSuccess { Log.i(TAG, "FCM 토큰 등록 ok ($reason, $role)") }
                    .onFailure {
                        Log.w(TAG, "FCM 토큰 등록 실패 ($reason, $role): ${it.message}")
                        // ponytail: 프로세스 안 재시도 4회(5·15·45·135초, 약 3분). 프로세스가 죽거나 더 오래 끊기면 다음 onResume 까지 비어 있다 — 실사용자가 생기면 WorkManager(네트워크 제약)로 옮긴다.
                        if (transient(it) && attempt < RETRY_DELAYS_MS.size) {
                            retry = ServiceLocator.scanScope.launch {
                                delay(RETRY_DELAYS_MS[attempt])
                                sync(app, "retry${attempt + 1}", attempt + 1)
                            }
                        }
                    }
            }
        }
    }

    // ponytail: 홈이 보일 때마다 같은 토큰도 다시 보낸다(서버가 200 으로 받고, 서버 DB 를 비워도 스스로 복구된다) — 트래픽이 문제 되면 (토큰, 역할) 캐시 + 유효 기간으로.
    private suspend fun register(role: Role) {
        val token = Tasks.await(FirebaseMessaging.getInstance().token, TIMEOUT_S, TimeUnit.SECONDS)
        NetworkModule.coreApi.registerFcmToken(
            FcmTokenRequest(
                userId = if (role == Role.GUARDIAN) ServiceLocator.DEMO_GUARDIAN_ID else ServiceLocator.DEMO_CHILD_ID,
                role = role.name.lowercase(),
                fcmToken = token,
            )
        )
    }

    /** 네트워크(서버 POST) 또는 FCM 자체(Tasks.await 가 ExecutionException·TimeoutException 으로 감싸 던진다)의 일시적 실패. */
    private fun transient(t: Throwable): Boolean =
        t is IOException || t is TimeoutException || (t is ExecutionException && t.cause is IOException)

    private const val TIMEOUT_S = 10L
    private val RETRY_DELAYS_MS = longArrayOf(5_000, 15_000, 45_000, 135_000)
}

/**
 * 서버1 409 본문 `{"detail": {"code", "message"}}`(계약 C1)에서 (code, message). 옛 서버1의 문자열 detail 이면
 * (null, 그 문자열), 본문이 없거나 깨졌으면 (null, null).
 */
internal fun conflictOf(errorBody: String?): Pair<String?, String?> = runCatching {
    when (val d = Json.parseToJsonElement(errorBody!!).jsonObject["detail"]) {
        is JsonObject -> d["code"]?.jsonPrimitive?.contentOrNull to d["message"]?.jsonPrimitive?.contentOrNull
        is JsonPrimitive -> null to d.contentOrNull
        else -> null to null
    }
}.getOrDefault(null to null)

/**
 * 409 뒤 토큰을 지우고 한 번 더 보낼지.
 *
 * - `ROLE_MISMATCH`: 서버에 이 ID 가 다른 역할로 사전 등록돼 있다. 토큰 탓이 아니라 바꿔도 같은 409 다.
 * - `onNewToken`: 방금 발급된 토큰이 409 면 여기서 또 지울 때 새 토큰 → onNewToken → 409 → 지우기가 끝없이 돈다
 *   (2026-09-27 재검토). 코드가 `TOKEN_IN_USE` 여도 지키는 마지막 둑이다.
 * - `TOKEN_IN_USE`·모르는 코드·코드 없는 옛 서버1: 한 번 바꿔 본다(원래 동작).
 */
internal fun rotateOnConflict(code: String?, reason: String): Boolean =
    reason != "onNewToken" && code != "ROLE_MISMATCH"
