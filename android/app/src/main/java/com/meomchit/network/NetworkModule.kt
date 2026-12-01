package com.meomchit.network

import com.meomchit.BuildConfig
import com.meomchit.network.api.AnalysisApi
import com.meomchit.network.api.CoreApi
import com.meomchit.network.fake.FakeAnalysisApi
import com.meomchit.network.fake.FakeCoreApi
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Retrofit 배선. **Base URL 이 둘**이라는 것이 이 파일의 존재 이유다
 * (API_CONTRACT 0절 — 서버1 `:8000` / 서버2 `:8001`).
 *
 * mock ↔ 실서버 전환은 [NetworkModule.analysisApi] · [NetworkModule.coreApi] 가
 * `BuildConfig.USE_FAKE_API` 를 보고 고르는 한 줄이다. 호출부는 인터페이스만 알기 때문에
 * ⑧ 통합에서 화면·리포지토리 코드를 건드릴 일이 없다.
 *
 *     ./gradlew assembleDebug -PmeomchitUseFakeApi=false   # 실서버로
 */
object NetworkModule {

    /** 서버가 아직 안 보내는 필드가 있어도 앱이 죽지 않게 한다. 통합 기간 내내 필요하다. */
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val apiKeyInterceptor = Interceptor { chain ->
        chain.proceed(
            chain.request().newBuilder()
                .addHeader("X-Api-Key", BuildConfig.API_KEY)   // 서버1 APP_API_KEY와 같은 값
                .addHeader("Accept", "application/json")
                .build()
        )
    }

    private fun client(timeoutSec: Long): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(apiKeyInterceptor)
            .addInterceptor(
                HttpLoggingInterceptor { msg -> android.util.Log.i("MeomchitNet", msg) }
                    .apply { level = HttpLoggingInterceptor.Level.BASIC }
            )
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .build()

    private fun retrofit(baseUrl: String, timeoutSec: Long): Retrofit =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client(timeoutSec))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    // 서버2는 리디렉션 추적·Playwright 폴백이 있어 서버1보다 느리다. 타임아웃을 따로 준다.
    val analysisApi: AnalysisApi by lazy {
        if (BuildConfig.USE_FAKE_API) FakeAnalysisApi()
        else retrofit(BuildConfig.BASE_URL_ANALYSIS, timeoutSec = 15).create(AnalysisApi::class.java)
    }

    val coreApi: CoreApi by lazy {
        if (BuildConfig.USE_FAKE_API) FakeCoreApi()
        else retrofit(BuildConfig.BASE_URL_CORE, timeoutSec = 8).create(CoreApi::class.java)
    }

    /** 지금 무엇을 보고 있는지 — 개발용 표시에 쓴다. */
    val describe: String
        get() = if (BuildConfig.USE_FAKE_API) "mock"
        else "실서버 core=${BuildConfig.BASE_URL_CORE} analysis=${BuildConfig.BASE_URL_ANALYSIS}"
}
