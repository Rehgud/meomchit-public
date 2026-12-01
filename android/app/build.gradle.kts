import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// ⑧ FCM. google-services.json 은 커밋하지 않는다(.gitignore, 서버1 담당이 따로 준다). 파일이 없는 클론에서도
// 빌드가 돌도록 있을 때만 붙인다 — 없으면 FirebaseApp 이 생기지 않고 FcmToken 이 등록을 건너뛴다(푸시만 안 온다).
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")

// gradle.properties 값을 -P 로 덮어쓸 수 있게 한다.
//   ./gradlew assembleDebug -PmeomchitUseFakeApi=false
fun prop(name: String, default: String): String =
    (project.findProperty("meomchit${name.replaceFirstChar { it.uppercase() }}") ?: default).toString()

android {
    namespace = "com.meomchit"
    compileSdk = 35                 // 34 아님. androidx 최신 계열이 35 이상 컴파일을 요구한다.
    buildToolsVersion = "35.0.1"    // 설치된 build-tools 에 맞춘다. 생략하면 35.0.0 을 받으러 간다.

    defaultConfig {
        applicationId = "com.meomchit"   // adb shell am start -n com.meomchit/.MainActivity
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        vectorDrawables.useSupportLibrary = true
    }

    buildFeatures {
        compose = true
        buildConfig = true          // AGP 8 부터 기본 false. 빼면 BuildConfig 상수가 안 생긴다.
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            buildConfigField("boolean", "USE_FAKE_API", prop("useFakeApi", "true"))
            buildConfigField("String", "BASE_URL_CORE", "\"${prop("coreUrl", "http://10.0.2.2:8000/")}\"")
            buildConfigField("String", "BASE_URL_ANALYSIS", "\"${prop("analysisUrl", "http://10.0.2.2:8001/")}\"")
            buildConfigField("String", "API_KEY", "\"${prop("apiKey", "changeme-app-key")}\"")
            buildConfigField("boolean", "UI_PLAYGROUND", prop("uiPlayground", "true"))
            // ⑤: 앱이 직접 POST /v1/events 를 보낸다. 서버2 체이닝(계약 8-1)이 생기면 -PmeomchitAppReportsEvents=false
            buildConfigField("boolean", "APP_REPORTS_EVENTS", prop("appReportsEvents", "true"))
            // 개발용 푸시 리시버(adb am broadcast)는 개발용 띠와 같은 스위치로 켜고 끈다.
            manifestPlaceholders["devPush"] = prop("uiPlayground", "true")
        }
        release {
            // P0 에서는 R8 을 켜지 않는다. kotlinx-serialization·Retrofit keep 규칙을 지금
            // 맞추는 건 시연에 아무 값도 더하지 않고 디버깅만 어렵게 만든다.
            isMinifyEnabled = false
            buildConfigField("boolean", "USE_FAKE_API", "false")
            buildConfigField("String", "BASE_URL_CORE", "\"${prop("coreUrl", "http://10.0.2.2:8000/")}\"")
            buildConfigField("String", "BASE_URL_ANALYSIS", "\"${prop("analysisUrl", "http://10.0.2.2:8001/")}\"")
            buildConfigField("String", "API_KEY", "\"${prop("apiKey", "changeme-app-key")}\"")
            buildConfigField("boolean", "UI_PLAYGROUND", "false")
            buildConfigField("boolean", "APP_REPORTS_EVENTS", "true")
            manifestPlaceholders["devPush"] = "false"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // JVM 단위 테스트에서 android.util.Log 가 "not mocked" 로 터지지 않게 한다(GuardianAlertRepositoryTest).
    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.vm.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    implementation(libs.zxing.embedded)

    testImplementation(libs.junit)
}
