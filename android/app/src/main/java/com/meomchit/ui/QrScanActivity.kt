package com.meomchit.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.meomchit.BuildConfig
import com.meomchit.ui.component.PrimaryAction
import com.meomchit.ui.component.Prose
import com.meomchit.ui.component.TextAction
import com.meomchit.ui.theme.Dim
import com.meomchit.ui.theme.Ink
import com.meomchit.ui.theme.InkSecondary
import com.meomchit.ui.theme.Paper
import com.meomchit.ui.theme.ProvideTextSize
import com.meomchit.ui.theme.Type
import com.meomchit.ui.theme.compactHeight
import com.meomchit.ui.theme.edgeToEdgeOnPaper

/**
 * QR 코드 확인(큐싱) — 홈의 [QR 코드 확인하기]가 연다. 카메라로 QR 코드를 읽어 링크가 나오면 확인 화면
 * ([WarnActivity.checkIntent])으로 넘기고 닫힌다. 판정은 문자 속 링크와 같은 길이다([com.meomchit.analysis.ScanPipeline.checkLink]).
 *
 * 카메라와 인식은 ZXing(`zxing-android-embedded`)의 [DecoratedBarcodeView] 를 그대로 쓰고 안내 문장·[닫기]만 우리 것으로 둘렀다.
 * 라이브러리의 기본 화면(CaptureActivity)은 영어 안내가 작게 깔리고 닫는 버튼이 없다 — 뒤로가기를 모르면 빠져나올 수 없다.
 *
 * 카메라는 홈의 관문(문자·알림·기본 브라우저)과 같은 모양으로 묻는다: 왜 필요한지와 무엇을 누를지를 먼저 말하고 버튼을 둔다.
 */
class QrScanActivity : ComponentActivity() {

    /** 같은 QR 코드가 1초에 여러 번 읽힌다. 확인 화면은 한 번만 연다. */
    private var handled = false

    /** 방금 읽은 QR 코드에 링크가 없었다. 다른 QR 코드를 읽으면(링크가 있으면) 화면이 넘어간다. */
    private var noLink by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        edgeToEdgeOnPaper()
        super.onCreate(savedInstanceState)
        setContent { ProvideTextSize { Scanner() } }
        // 개발용: 카메라 없이 읽은 셈 친다(에뮬레이터 카메라에는 QR 코드를 비출 수 없다). MainActivity 의 `--es qr "…"` 가 넘겨준다.
        if (BuildConfig.UI_PLAYGROUND) intent?.getStringExtra(EXTRA_DEV_TEXT)?.let(::onText)
    }

    private fun onText(text: String) {
        if (handled) return
        val link = linkInQr(text)
        if (link == null) {
            noLink = true
            return
        }
        handled = true
        Log.i(TAG, "QR 코드 읽음 host=${Uri.parse(link).host}")
        startActivity(WarnActivity.checkIntent(this, link, openIfSafe = false))
        finish()
    }

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    @Composable
    private fun Scanner() {
        var granted by remember { mutableStateOf(hasCamera()) }
        // null = 아직 묻지 않았다 · false = 방금 거부했다(다시 물을 수 있다) · true = "다시 묻지 않음" — 설정에서만 켤 수 있다.
        var refused by remember { mutableStateOf<Boolean?>(null) }
        var cameraFailed by remember { mutableStateOf(false) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            granted = ok
            if (!ok) refused = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        }
        // 설정 화면에서 허용하고 돌아왔을 때.
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = hasCamera() }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(Paper)
                .windowInsetsPadding(WindowInsets.systemBars),
        ) {
            if (granted && !cameraFailed) {
                Heading("QR 코드를 네모 안에 비춰 주세요", "링크가 있으면 열기 전에 확인해 드려요.", keepBody = false)
                Spacer(Modifier.height(Dim.gapBlock))
                Camera(Modifier.weight(1f).fillMaxWidth(), onText = ::onText, onError = { cameraFailed = true })
                if (noLink) {
                    Spacer(Modifier.height(Dim.gapTight))
                    Prose("이 QR 코드에는 링크가 없어요.", Modifier.padding(horizontal = Dim.gutter), style = Type.Body18.copy(color = Ink))
                }
                Spacer(Modifier.height(Dim.gapTight))
                PrimaryAction("닫기", ::finish, Modifier.padding(horizontal = Dim.gutter))
            } else {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    when {
                        cameraFailed -> Heading("카메라를 열지 못했어요", "잠시 뒤 다시 해 주세요.")
                        refused == true -> Heading(
                            "아직 QR 코드를 읽을 수 없어요",
                            "설정 화면에서 '카메라'를 허용해 주세요.\n아래 버튼을 누르면 설정 화면이 열려요.",
                        )
                        refused == false -> Heading(
                            "아직 QR 코드를 읽을 수 없어요",
                            "$WHY\n방금 화면에서 '앱 사용 중에만 허용'을 눌러야 켜져요. 다시 한 번 눌러 주세요.",
                        )
                        else -> Heading("아직 QR 코드를 읽을 수 없어요", "$WHY\n아래 버튼을 누르고 '앱 사용 중에만 허용'을 눌러 주세요.")
                    }
                    Spacer(Modifier.height(Dim.gapScreen))
                }
                if (cameraFailed) {
                    PrimaryAction("닫기", ::finish, Modifier.padding(horizontal = Dim.gutter))
                } else {
                    PrimaryAction(
                        if (refused == true) "설정에서 허용하기" else "카메라 켜기",
                        onClick = {
                            if (refused == true) {
                                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                            } else {
                                ask.launch(Manifest.permission.CAMERA)
                            }
                        },
                        Modifier.padding(horizontal = Dim.gutter),
                    )
                    Spacer(Modifier.height(Dim.gapTight))
                    TextAction("닫기", ::finish)
                }
            }
            Spacer(Modifier.height(Dim.screenBottom))
        }
    }

    /**
     * 머리 — 워드마크·제목·한 줄. 낮은 화면(가로·큰 글자)에서는 워드마크를 빼고, 카메라 화면이면 한 줄도 빼서 카메라 칸을 남긴다.
     * 카메라가 꺼진 화면(권한·오류)은 그 한 줄이 본론이라 남긴다([keepBody]).
     */
    @Composable
    private fun Heading(title: String, body: String, keepBody: Boolean = true) {
        val tight = compactHeight
        Spacer(Modifier.height(if (tight) Dim.gapTight else Dim.screenTop))
        if (!tight) {
            BasicText("멈칫", Modifier.padding(horizontal = Dim.gutter), style = Type.Wordmark18.copy(color = InkSecondary))
            Spacer(Modifier.height(Dim.gapSection))
        }
        Prose(title, Modifier.padding(horizontal = Dim.gutter), style = Type.Title28.copy(color = Ink))
        if (!tight || keepBody) {
            Spacer(Modifier.height(Dim.gapTight))
            Prose(body, Modifier.padding(horizontal = Dim.gutter), style = Type.Body18.copy(color = Ink))
        }
    }

    /**
     * 카메라 미리보기. 앞에 있을 때만 카메라를 잡는다 — 붙는 순간 지금 상태까지의 생명주기 이벤트를 받으므로 이미 RESUMED 면 바로 켜진다.
     * 화면을 떠나면(확인 화면으로 넘어가거나 닫으면) 놓는다.
     */
    @Composable
    private fun Camera(modifier: Modifier, onText: (String) -> Unit, onError: () -> Unit) {
        val context = LocalContext.current
        val view = remember {
            DecoratedBarcodeView(context).apply {
                decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
                // 안내는 위의 문장이 한다(라이브러리 기본 안내는 영어다).
                statusView.visibility = View.GONE
                // 가운데 붉은 선은 우리 화면에서 🔴 로 읽힌다 — 빨강은 위험에만 쓴다(DESIGN 3절).
                viewFinder.setLaserVisibility(false)
                barcodeView.addStateListener(object : CameraPreview.StateListener {
                    override fun previewSized() = Unit
                    override fun previewStarted() = Unit
                    override fun previewStopped() = Unit
                    override fun cameraClosed() = Unit
                    override fun cameraError(error: Exception) {
                        Log.w(TAG, "카메라를 열지 못했다", error)
                        onError()
                    }
                })
                decodeContinuous { r -> r.text?.let(onText) }
            }
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, e ->
                when (e) {
                    Lifecycle.Event.ON_RESUME -> view.resume()
                    Lifecycle.Event.ON_PAUSE -> view.pause()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                view.pause()
            }
        }
        AndroidView({ view }, modifier)
    }

    companion object {
        /** 개발용(UI_PLAYGROUND): 카메라 대신 이 글자를 읽은 것으로 친다. */
        const val EXTRA_DEV_TEXT = "qr"
        private const val TAG = "Meomchit"
        private const val WHY = "QR 코드를 비춰 보려면 카메라가 필요해요."
    }
}

/**
 * QR 코드 글자에서 확인할 링크 하나. 없으면 null.
 *
 * 주소는 **고치지 않고** 그대로 쓴다 — 문자용 추출기(SmsUrlExtractor)는 한국어 문장 속 주소를 찾느라 한글·일부 기호에서 끊고
 * 호스트를 소문자로 바꾸는데, QR 코드의 주소를 잘라서 열면 엉뚱한 화면이 뜬다. 그 추출기를 쓰지 않는 까닭이 하나 더 있다:
 * 스킴 없는 `단어.com` 도 링크로 보므로 와이파이 QR 코드(`WIFI:S:집;P:pass.com;;`)의 비밀번호가 링크가 된다.
 * 그래서 `http(s)://` 가 붙은 주소와, 스킴 없이 `www.` 로 시작하는 주소 한 줄(전단지 QR 코드에 있다)만 받는다.
 */
internal fun linkInQr(text: String): String? {
    val t = text.trim()
    WEB_URL.find(t)?.let { return it.value }
    return if (BARE_WWW.matches(t)) "http://$t" else null
}

private val WEB_URL = Regex("https?://[^\\s/?#]+\\S*", RegexOption.IGNORE_CASE)
private val BARE_WWW = Regex("www\\.[^\\s/?#]+\\.\\S+", RegexOption.IGNORE_CASE)
