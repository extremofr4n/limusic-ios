package com.simohypers.limusic

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.window.ComposeUIViewController
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.NetworkClient
import coil3.network.NetworkFetcher
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.ktor3.asNetworkClient
import coil3.request.crossfade
import com.eygraber.uri.Uri
import com.simohypers.limusic.common.AppIdentity
import com.simohypers.limusic.common.AppVisible
import com.simohypers.limusic.common.Connectivity
import com.simohypers.limusic.common.FIRST_TIME_MIGRATION
import com.simohypers.limusic.common.SELECTED_LANGUAGE
import com.simohypers.limusic.common.STATUS_DONE
import com.simohypers.limusic.common.SUPPORTED_LANGUAGE
import com.simohypers.limusic.common.SUPPORTED_LOCATION
import com.simohypers.limusic.data.di.loader.loadAllModules
import com.simohypers.limusic.data.mediaservice.retainedOfflineArtwork
import com.simohypers.limusic.di.viewModelModule
import com.simohypers.limusic.diagnostics.flushCrashReport
import com.simohypers.limusic.diagnostics.installCrashReporter
import com.simohypers.limusic.domain.data.model.intent.GenericIntent
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.expect.cachesSubdirectory
import com.simohypers.limusic.expect.documentsSubdirectory
import com.simohypers.limusic.lastfm.configLastfm
import com.simohypers.limusic.logger.Logger
import com.simohypers.limusic.logger.iosOsLogWriter
import com.simohypers.limusic.network.platformHttpClient
import com.simohypers.limusic.nowplaying.NowPlayingBridge
import com.simohypers.limusic.utils.NetworkFirstInterceptor
import com.simohypers.limusic.utils.appVersionName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.TimeSource
import com.simohypers.limusic.viewModel.SharedViewModel
import com.simohypers.limusic.viewModel.changeLanguageNative
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.first
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import org.koin.core.context.loadKoinModules
import org.koin.core.context.startKoin
import org.koin.mp.KoinPlatform
import platform.Foundation.NSBundle
import platform.Foundation.NSLocale
import platform.Foundation.NSDate
import platform.Foundation.countryCode
import platform.Foundation.currentLocale
import platform.Foundation.preferredLanguages
import platform.UIKit.UIColor
import platform.UIKit.UIDevice
import platform.UIKit.UIFont
import platform.UIKit.UIFontWeightRegular
import platform.UIKit.UIScreen
import platform.UIKit.UITextView
import platform.UIKit.UIViewController

/**
 * The iOS counterpart of `LimusicApplication` + `MainActivity`: install the log, the Koin graph
 * and the image loader once, then hand Compose the root view controller.
 *
 * A startup failure is shown instead of aborting: on a device with no Xcode attached, the only
 * way to read a Kotlin exception is to draw it, and to write it to `Documents/logs/boot.log`
 * synchronously (the normal log writer is asynchronous and loses its tail when the process dies).
 */
fun MainViewController(): UIViewController {
    bootstrapExternalPlayback()
    val failure = bootFailure
    return if (failure == null) {
        val systemLanguages = NSLocale.preferredLanguages.mapNotNull { it as? String }
        ComposeUIViewController { BootContent(systemLanguages) }
    } else {
        errorViewController(failure)
    }
}

fun bootstrapExternalPlayback(): Boolean {
    if (!booted) {
        booted = true
        ForegroundTrace.record("bootstrap_started")
        installCrashReporter(documentsSubdirectory("logs"))
        bootFailure = startLimusic()
        ForegroundTrace.record(if (bootFailure == null) "bootstrap_ready" else "bootstrap_failed")
    }
    return bootFailure == null
}

private const val TAG = "Boot"

private var booted = false
private var bootFailure: Throwable? = null

/** A link that arrived before Koin was up, delivered as soon as it is. */
private var pendingUrl: String? = null

/**
 * The iOS counterpart of Android's `onNewIntent`: a `limusic://` link opened by the system (the
 * Discord sign-in redirect, a track or playlist shared to the app, a room QR code, a launcher
 * shortcut). It becomes the same `GenericIntent` the activity builds, so the router handles both
 * platforms from one place.
 */
fun handleOpenUrl(url: String) {
    Logger.i(TAG, "open url: $url")
    pendingUrl = url
    deliverPendingUrl()
}

private fun deliverPendingUrl() {
    val url = pendingUrl ?: return
    val viewModel = runCatching { KoinPlatform.getKoin().get<SharedViewModel>() }.getOrNull() ?: return
    pendingUrl = null
    viewModel.setIntent(GenericIntent(data = Uri.parse(url)))
}

private fun startLimusic(): Throwable? =
    try {
        mark("log file")
        Logger.setBaseLogWriters(iosOsLogWriter())
        Logger.enableFileLogging(documentsSubdirectory("logs"))
        flushCrashReport()
        val version = appVersionName()
        val system = UIDevice.currentDevice.systemVersion
        Logger.i("App", "started $version on iOS $system")

        mark("last.fm")
        configLastfm(BuildKonfig.lastfmApiKey, BuildKonfig.lastfmSecret)

        mark("koin modules")
        startKoin {
            loadAllModules(
                AppIdentity(
                    applicationId = NSBundle.mainBundle.bundleIdentifier ?: "com.simohypers.limusic",
                    versionName = version,
                    platform = "iOS $system",
                    isDevBuild = false,
                ),
            )
            loadKoinModules(viewModelModule)
        }

        mark("image loader")
        // Same role as LimusicApplication's ImageLoader factory: one disk cache for every cover.
        SingletonImageLoader.setSafe { context -> imageLoader(context) }

        mark("now playing")
        // Android gets the lock screen from Media3's MediaSession; iOS has to be fed by hand.
        // Failure here must not take the app down, so it is logged and skipped.
        runCatching { NowPlayingBridge.start() }
            .onFailure { Logger.e(TAG, "now-playing bridge failed: ${it.message}", it) }

        // A limusic:// link can be the reason the app was launched: hold it until Koin exists.
        deliverPendingUrl()

        mark("startup done")
        null
    } catch (t: Throwable) {
        Logger.e(TAG, "startup failed: ${t.message}", t)
        recordSync("startup failed", t.stackTraceToString())
        t
    }

/** Announces a step on disk before running it, so a hard crash still names its last step. */
private fun mark(step: String) = recordSync(step, null)

@OptIn(ExperimentalForeignApi::class)
private fun recordSync(
    step: String,
    detail: String?,
) {
    runCatching {
        val path = "${documentsSubdirectory("logs")}/boot.log".toPath()
        FileSystem.SYSTEM.appendingSink(path).buffer().use { sink ->
            sink.writeUtf8("${NSDate().description} $step\n")
            if (detail != null) sink.writeUtf8("$detail\n\n")
        }
    }
}

private suspend fun initializeLocale(systemLanguages: List<String>) {
    val dataStoreManager = KoinPlatform.getKoin().get<DataStoreManager>()
    val storedLanguage = dataStoreManager.getString(SELECTED_LANGUAGE).first()
    val resolvedLanguage =
        when {
            storedLanguage != null && storedLanguage in SUPPORTED_LANGUAGE.codes -> storedLanguage

            storedLanguage.isNullOrBlank() -> {
                val match =
                    systemLanguages.firstNotNullOfOrNull { tag ->
                            val prefix = tag.substringBefore('-').substringBefore('_').lowercase()
                            SUPPORTED_LANGUAGE.codes.firstOrNull {
                                it.substringBefore('-').lowercase() == prefix
                            }
                        }
                match ?: SUPPORTED_LANGUAGE.codes.first()
            }

            else -> {
                val prefix = storedLanguage.substringBefore('-').substringBefore('_').lowercase()
                SUPPORTED_LANGUAGE.codes.firstOrNull {
                    it.substringBefore('-').lowercase() == prefix
                } ?: SUPPORTED_LANGUAGE.codes.first()
            }
        }
    if (resolvedLanguage != storedLanguage) {
        Logger.i(TAG, "language: $storedLanguage -> $resolvedLanguage")
        dataStoreManager.putString(SELECTED_LANGUAGE, resolvedLanguage)
    }
    changeLanguageNative(resolvedLanguage)

    if (dataStoreManager.getString("location").first().isNullOrBlank()) {
        val countryCode = NSLocale.currentLocale.countryCode
        val location =
            countryCode?.takeIf { code ->
                SUPPORTED_LOCATION.items.any { it.toString() == code }
            } ?: "US"
        Logger.i(TAG, "location: default $location")
        dataStoreManager.setLocation(location)
    }
    if (dataStoreManager.getString(FIRST_TIME_MIGRATION).first() != STATUS_DONE) {
        dataStoreManager.putString(FIRST_TIME_MIGRATION, STATUS_DONE)
    }
}

@Composable
private fun BootContent(systemLanguages: List<String>) {
    LaunchedEffect(Unit) { initializeLocale(systemLanguages) }
    LaunchedEffect(Unit) {
        AppVisible.state.collectLatest { active ->
            if (active) withFrameNanos { ForegroundTrace.record("first_interactive_frame") }
        }
    }
    App()
}

@OptIn(ExperimentalForeignApi::class)
private fun errorViewController(error: Throwable): UIViewController {
    val controller = UIViewController()
    controller.view.backgroundColor = UIColor.whiteColor
    val view =
        UITextView(frame = UIScreen.mainScreen.bounds).apply {
            this.text = "Limusic n'a pas pu démarrer.\n\n$error\n\n${error.stackTraceToString()}"
            font = UIFont.monospacedSystemFontOfSize(11.0, UIFontWeightRegular)
        }
    controller.view.addSubview(view)
    return controller
}

private fun imageLoader(context: PlatformContext): ImageLoader =
    ImageLoader.Builder(context)
        .components {
            add(NetworkFirstInterceptor(
                mayRefresh = { AppVisible.state.value && Connectivity.state.value.validated },
                retainedArtwork = ::retainedOfflineArtwork,
                cacheKey = ::publicArtworkCacheKey,
                report = ForegroundTrace::artwork,
                imageLoader = { SingletonImageLoader.get(context) },
            ))
            add(NetworkFetcher.Factory(networkClient = { ArtworkNetworkClient(platformHttpClient().asNetworkClient()) }))
        }
        .interceptorCoroutineContext(Dispatchers.IO)
        .memoryCache { MemoryCache.Builder().maxSizeBytes(48L * 1024 * 1024).weakReferencesEnabled(false).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(cachesSubdirectory("image_cache").toPath())
                .maxSizeBytes(512L * 1024 * 1024)
                .build()
        }
        .crossfade(false)
        .build()

/** Only public video thumbnail paths have a stable identity independent of URL signing. */
internal fun publicArtworkCacheKey(url: String): String {
    val path = url.substringBefore('?')
    if (!PUBLIC_VIDEO_THUMBNAIL.matches(path) || path == url) return url
    val query = url.substringAfter('?').split('&').filterNot { it.substringBefore('=') in THUMBNAIL_SIGNATURE_KEYS }
    return if (query.isEmpty()) path else "$path?${query.joinToString("&")}"
}

private val PUBLIC_VIDEO_THUMBNAIL = Regex("https?://i\\.ytimg\\.com/(?:vi|vi_webp)/[A-Za-z0-9_-]+/[A-Za-z0-9_.-]+")
private val THUMBNAIL_SIGNATURE_KEYS = setOf("expire", "sig", "signature", "lsig")

/** Coil's Ktor fetcher expresses a cache-only miss as an HTTP header. Stop it before Ktor. */
internal class ArtworkNetworkClient(private val delegate: NetworkClient) : NetworkClient {
    override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
        val cacheOnly = request.headers["Cache-Control"]?.split(',')?.any { it.trim().equals("only-if-cached", true) } == true
        return if (cacheOnly) block(NetworkResponse(code = 504)) else delegate.executeRequest(request, block)
    }
}

internal object ForegroundTrace {
    private val began = MutableStateFlow(TimeSource.Monotonic.markNow())
    private val firstArtwork = MutableStateFlow(false)

    fun begin() {
        began.value = TimeSource.Monotonic.markNow()
        firstArtwork.value = false
        record("will_enter_foreground")
    }

    fun record(stage: String) {
        Logger.i("Foreground", "stage=$stage elapsed_ms=${began.value.elapsedNow().inWholeMilliseconds}")
    }

    fun artwork(source: String) {
        if (AppVisible.state.value && source != "network_error" && firstArtwork.compareAndSet(false, true)) {
            record("artwork_ready source=$source")
        }
    }
}

/** UIApplicationDelegate bridge: retained completion runs after native background events drain. */
fun handleBackgroundDownloads(identifier: String, completion: BackgroundDownloadCompletion) {
    com.simohypers.limusic.data.mediaservice.IosBackgroundDownloads.receiveEvents(identifier) {
        completion.complete()
    }
}

/** Exported as a Swift protocol: no ambiguous Kotlin Unit-returning block or Operation scheduling. */
interface BackgroundDownloadCompletion {
    fun complete()
}

/** A hosted test must distinguish the real app from the boot-error fallback controller. */
fun nativeStartupSucceeded(): Boolean = booted && bootFailure == null


/** Shared reachability state for bounded offline playback bookkeeping and retries. */
fun updateNativeConnectivity(hasNetwork: Boolean, cellular: Boolean) {
    val network = (if (cellular) 2L else 1L).takeIf { hasNetwork }
    com.simohypers.limusic.common.Connectivity.update(network, validated = hasNetwork, cellular = cellular)
}
