/*
 * Copyright 2024 Zakir Sheikh
 *
 * Created by Zakir Sheikh on 20-07-2024.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

@file:OptIn(ExperimentalFoundationApi::class)

package com.zs.gallery

import com.zs.gallery.common.tr
import com.zs.gallery.common.photosText
import android.annotation.SuppressLint
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.util.Log
import android.view.WindowManager.LayoutParams
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.GetApp
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Store
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.zs.compose.foundation.Amber
import com.zs.compose.foundation.getText2
import com.zs.compose.foundation.runCatching
import com.zs.compose.theme.snackbar.SnackbarDuration
import com.zs.compose.theme.snackbar.SnackbarHostState
import com.zs.compose.theme.snackbar.SnackbarResult
import com.zs.core.BuildConfig
import com.zs.core.analytics.Analytics
import com.zs.core.billing.Paymaster
import com.zs.core.billing.Product
import com.zs.core.billing.Purchase
import com.zs.core.billing.purchased
import com.zs.core.common.showPlatformToast
import com.zs.core.getPackageInfoCompat
import com.zs.core.market.AppMarketManager
import com.zs.gallery.common.IAP_BUY_ME_COFFEE
import com.zs.gallery.common.SystemFacade
import com.zs.gallery.common.WindowStyle
import com.zs.gallery.common.domain
import com.zs.gallery.common.isInstalledFromPlayStore
import com.zs.gallery.common.isPlayStoreAvailable
import com.zs.gallery.common.products
import com.zs.gallery.files.RouteFiles
import com.zs.gallery.lockscreen.RouteLockScreen
import com.zs.gallery.settings.Settings
import com.zs.gallery.viewer.RouteIntentViewer
import com.zs.preferences.Key
import com.zs.preferences.Key.Key1
import com.zs.preferences.Key.Key2
import com.zs.preferences.Preferences
import com.zs.preferences.intPreferenceKey
import com.zs.preferences.longPreferenceKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.koin.android.ext.android.inject
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen as configSplashScreen
import androidx.navigation.NavController.OnDestinationChangedListener as NavDestListener

private const val TAG = "MainActivity"

// Minimum number of app launches before prompting for a review.
private const val MIN_LAUNCHES_BEFORE_REVIEW = 5

// Number of days to wait before showing the first review prompt.
private val INITIAL_REVIEW_DELAY = 1.days

// The maximum number of distinct promotional messages to display to the user.
private val MAX_PROMO_MESSAGES = 2

// The number of app launches to skip between showing consecutive promotional messages.
// After each promotional message is shown, the app will skip this many launches before
// potentially showing another promotional message.
private val PROMO_SKIP_LAUNCHES = 30


// Minimum number of days between subsequent review prompts.
// Since we cannot confirm if the user actually left a review, we use this interval
// to avoid prompting too frequently.
private val STANDARD_REVIEW_DELAY = 5.days
private val KEY_LAST_REVIEW_TIME = longPreferenceKey(TAG + "_last_review_time", 0)
private val KEY_APP_VERSION_CODE = intPreferenceKey(TAG + "_app_version_code", -1)

@Composable
private inline fun <S, O> Preferences.observeAsState(key: Key<S, O>): State<O?> {
    val flow = when (key) {
        is Key1 -> observe(key)
        is Key2 -> observe(key)
    }

    val first = remember(key.name) {
        runBlocking { flow.first() }
    }
    return flow.collectAsState(initial = first)
}

/**
 * @property inAppUpdateProgress A simple property that represents the progress of the in-app update.
 *        The progress value is a float between 0.0 and 1.0, indicating the percentage of the
 *        update that has been completed. The Float.NaN represents a default value when no update
 *        is going on.
 * @property timeAppWentToBackground The time in mills until the app was in background state. default value -1L
 * @property isAuthenticationRequired A boolean flag indicating whether authentication is required.
 */
open class MainActivity : ComponentActivity(), SystemFacade, NavDestListener {

    private val snackbarHostState: SnackbarHostState by inject()
    private val preferences: Preferences by inject()
    private var navController: NavHostController? = null

    private val paymaster by lazy {
        Paymaster(this, BuildConfig.PLAY_CONSOLE_APP_RSA_KEY, Paymaster.products)
    }

    var _style: Int by mutableIntStateOf(WindowStyle.FLAG_STYLE_AUTO)
    override var style: WindowStyle
        get() = WindowStyle(_style)
        set(value) { _style = value.value }
    var inAppUpdateProgress by mutableFloatStateOf(Float.NaN)
        private set

    /**
     * Timestamp (mills) indicating when the app last went to the background.
     *
     * Possible values:
     * - `-1L`: The app has just started and hasn't been in the background yet.
     * - `0L`: Unlocked, and not left since.
     * - `> 0L`: The time in milliseconds when the app last entered the background.
     */
    private var timeAppWentToBackground = -1L

    /** An "Edit with Gallery M" request that arrived while locked; opened right after unlocking. */
    private var pendingEdit: Intent? = null

    /** The fingerprint prompt is showing: its own PIN screen pausing us mustn't re-lock the app. */
    private var authInProgress = false

    /**
     * Checks if authentication is required.
     *
     * Authentication is not supported on Android versions below P.
     *
     * @return `true` if authentication should be shown, `false` otherwise.
     */
    private val isAuthenticationRequired: Boolean
        get() {
            // App lock is not supported on Android versions below P.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                return false
            }

            // If the timestamp is 0L, the user has recently unlocked the app,
            // so authentication is not required.
            if (timeAppWentToBackground == 0L) {
                return false
            }

            // Check the app lock timeout setting.
            return when (val timeoutValue = preferences[Settings.KEY_APP_LOCK_TIME_OUT]) {
                -1 -> false // App lock is disabled (timeout value of -1)
                0 -> true // Immediate authentication required (timeout value of 0)
                else -> {
                    // Calculate the time elapsed since the app went to background.
                    val currentTime = System.currentTimeMillis()
                    val timeSinceBackground = currentTime - timeAppWentToBackground
                    timeSinceBackground >= timeoutValue.minutes.inWholeMilliseconds
                }
            }
        }

    override fun onPause() {
        super.onPause()
        Log.d(TAG, "onPause")
        com.zs.gallery.common.FileJobs.onPaused(this)
    }

    override fun onStop() {
        super.onStop()
        // Stopped = really left (home, another app, screen off). Merely paused isn't leaving: that's
        // also a system dialog on top of us (confirm delete, permission, share sheet).
        Log.d(TAG, "onStop")
        if (!authInProgress) timeAppWentToBackground = System.currentTimeMillis()
    }

    // On a fresh start, timeAppWentToBackground is -1L; onCreate() then shows the lock screen itself.
    private val isLockDue get() = timeAppWentToBackground != -1L && isAuthenticationRequired

    private fun showLockScreen() {
        Log.d(TAG, "navigating -> RouteLockScreen.")
        // since navController doesn't support adding new dest at the bottom of topMost dest;
        // remove current destination to insert lock screen below
        if (navController?.currentDestination?.domain == RouteIntentViewer.domain) {
            navController?.popBackStack()
        }
        navController?.navigate(RouteLockScreen()) {
            launchSingleTop = true
        }
    }

    override fun onStart() {
        super.onStart()
        // Already here, not only in onResume: coming back to a system dialog left open, we stay
        // paused behind it and the photos would show around it.
        if (isLockDue) showLockScreen()
    }

    @SuppressLint("NewApi")
    override fun onResume() {
        super.onResume()
        paymaster.sync()
        Log.d(TAG, "onResume")
        val locking = isLockDue
        val onLockScreen = navController?.currentDestination?.domain == RouteLockScreen.domain
        // Copy/move leftovers waiting for a folder: only once the app is unlocked.
        if (!locking && !onLockScreen) {
            com.zs.gallery.common.FileJobs.onResumed(this)
            // Back in time: forget that absence, or it would count again after the next dialog.
            if (timeAppWentToBackground > 0L) timeAppWentToBackground = 0L
        }
        if (locking) {
            showLockScreen()
            // Ask for the fingerprint straight away instead of waiting for the button.
            unlock()
        }
    }

    override fun onDestroy() {
        paymaster.release()
        super.onDestroy()
    }

    override fun showToast(message: String, duration: Int) =
        showPlatformToast(message, duration)

    override fun showToast(message: Int, duration: Int) =
        showPlatformToast(message, duration)

    override fun <T> getDeviceService(name: String): T =
        getSystemService(name) as T

    @RequiresApi(Build.VERSION_CODES.P)
    override fun authenticate(
        subtitle: String?,
        desc: String?,
        onAuthenticated: () -> Unit,
    ) {
        Log.d(TAG, "preparing to show authentication dialog.")
        if (authInProgress) return
        authInProgress = true
        // Build the BiometricPrompt
        val prompt = BiometricPrompt.Builder(this).apply {
            setTitle(getString(R.string.lock_scr_title))
            if (subtitle != null) setSubtitle(subtitle)
            if (desc != null) setDescription(desc)
            // Set allowed authenticators for Android R and above
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            // Allow device credential fallback for Android Q
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q)
                setDeviceCredentialAllowed(true)
            // On Android P and below, BiometricPrompt crashes if a negative button is not set.
            // We provide a "Dismiss" button to avoid the crash, but this does not offer alternative
            // authentication (like PIN).
            // Future versions might include support for alternative authentication on older Android versions
            // if a compatibility library or API becomes available.
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P)
                setNegativeButton(getString(R.string.dismiss), mainExecutor, { _, _ -> })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                setConfirmationRequired(false)
            /*if (Build.VERSION.SDK_INT >= 35) {
                setLogoRes(R.drawable.ic_app)
            }*/
        }.build()
        // Start the authentication process
        prompt.authenticate(
            CancellationSignal(),
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                // Implement callback methods for authentication events (success, error, etc.)
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    authInProgress = false
                    // Verified just now: an earlier absence no longer counts.
                    timeAppWentToBackground = 0L
                    onAuthenticated()
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    showToast(getString(R.string.msg_auth_failed))
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    super.onAuthenticationError(errorCode, errString)
                    authInProgress = false
                    // Left the app while the prompt was up: count that as going to the background.
                    if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                        if (timeAppWentToBackground != -1L) timeAppWentToBackground = System.currentTimeMillis()
                        return
                    }
                    // Cancelled by the user: no need for a toast about it.
                    if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) return
                    showToast(getString(R.string.msg_auth_error_s, errString))
                }
            }
        )
    }

    @SuppressLint("NewApi")
    override fun unlock() = authenticate() {
        val navController = navController ?: return@authenticate
        // Check if the start destination needs to be updated
        // Update the start destination to RouteTimeline
        if (navController.graph.startDestinationRoute == RouteLockScreen()) {
            Log.d(TAG, "unlock: updating start destination")
            navController.graph.setStartDestination(RouteFiles())
            navController.navigate(RouteFiles()) {
                popUpTo(RouteLockScreen()) {
                    inclusive = true
                }
            }
        } else {
            Log.d(TAG, "unlock: poping lock_screen from graph")
            // If the start destination is already RouteTimeline, just pop back
            if (navController.currentDestination?.domain == RouteLockScreen.domain)
                navController.popBackStack()
        }
        // Opened to edit something (screenshot pop-up): go there now, not to the grid.
        pendingEdit?.let { pendingEdit = null; openCrop(it) }
        com.zs.gallery.common.FileJobs.onResumed(this)
    }

    override fun showSnackbar(
        message: CharSequence,
        icon: ImageVector?,
        accent: Color,
        duration: SnackbarDuration,
    ) {
        lifecycleScope.launch {
            snackbarHostState.showSnackbar(
                message = message,
                icon = icon,
                accent = accent,
                duration = duration
            )
        }
    }

    override fun showSnackbar(
        message: Int,
        icon: ImageVector?,
        accent: Color,
        duration: SnackbarDuration,
    ) = showSnackbar(
        resources.getText2(id = message),
        icon = icon,
        accent = accent,
        duration = duration
    )

    @Composable
    @NonRestartableComposable
    override fun <S, O> observeAsState(key: Key1<S, O>) =
        preferences.observeAsState(key = key)

    @Composable
    @NonRestartableComposable
    override fun <S, O> observeAsState(key: Key2<S, O>) =
        preferences.observeAsState(key = key) as State<O>

    @Composable
    @NonRestartableComposable
    override fun observePurchaseAsState(id: String): State<Purchase?> {
        return produceState(remember(id) { paymaster.purchases.value.find { it.id == id } }) {
            paymaster.purchases.map { it.find { it.id == id } }.collect {
                value = it  // updating purchase
            }
        }
    }

    override fun launch(intent: Intent, options: Bundle?) =
        startActivity(intent, options)

    override fun initiateUpdateFlow(report: Boolean) {
        val manager = AppMarketManager()
        lifecycleScope.launch {
            manager.initiateUpdateFlow(this@MainActivity){result ->
                return@initiateUpdateFlow  when(result){
                    AppMarketManager.UPDATE_NOT_AVAILABLE -> {
                        if (report) showToast(R.string.msg_update_not_available)
                        AppMarketManager.ACTION_IGNORE
                    }

                    AppMarketManager.UPDATE_NOT_SUPPORTED -> {
                        /*No-op*/
                        AppMarketManager.ACTION_IGNORE
                    }

                    AppMarketManager.UPDATE_DOWNLOADED -> {
                        // else show the toast.
                        val res = snackbarHostState.showSnackbar(
                            message = resources.getText2(R.string.msg_new_update_downloaded),
                            action = resources.getText2(R.string.install),
                            duration = SnackbarDuration.Long,
                            icon = Icons.Outlined.NewReleases
                        )
                        // complete update when ever user clicks on action.
                        if (res == SnackbarResult.ActionPerformed) AppMarketManager.ACTION_INSTALL
                        else AppMarketManager.ACTION_IGNORE
                    }
                    // progress
                    else -> {
                        inAppUpdateProgress = result
                        Log.d(TAG, "initiateUpdateFlow: $result")
                        AppMarketManager.ACTION_IGNORE
                    }
                }
            }
        }
    }

    override fun initiateReviewFlow() {
        lifecycleScope.launch {
            // Get the app launch count from preferences.
            val count = preferences[Settings.KEY_LAUNCH_COUNTER]
            // Check if the minimum launch count has been reached.
            if (count < MIN_LAUNCHES_BEFORE_REVIEW)
                return@launch
            // Get the first install time of the app.
            // Check if enough time has passed since the first install.
            val firstInstallTime =
                packageManager.getPackageInfoCompat(packageName)?.firstInstallTime
                    ?: 0
            val currentTime = System.currentTimeMillis()
            if (currentTime - firstInstallTime < INITIAL_REVIEW_DELAY.inWholeMilliseconds)
                return@launch
            // Get the last time the review prompt was shown.
            // Check if enough time has passed since the last review prompt.
            val lastAskedTime = preferences[KEY_LAST_REVIEW_TIME]
            if (currentTime - lastAskedTime <= STANDARD_REVIEW_DELAY.inWholeMilliseconds)
                return@launch

            // Request and launch the review flow.
            runCatching(TAG) {
                val reviewManager = AppMarketManager()
                // Update the last asked time in preferences
                preferences[KEY_LAST_REVIEW_TIME] = System.currentTimeMillis()
                reviewManager.initiateReviewFlow(this@MainActivity)
                // Optionally log an event to Firebase Analytics.
                // host.fAnalytics.logReviewPromptShown()
            }
        }
    }

    override fun initiatePurchaseFlow(id: String) =
        paymaster.initiatePurchaseFlow(this, id)

    override fun getProductInfo(id: String): Product? =
        paymaster.details.value.find { it.id == id }

    override fun onDestinationChanged(
        cont: NavController,
        dest: NavDestination,
        args: Bundle?,
    ) {
        Analytics.getInstance().logEvent(Analytics.EVENT_SCREEN_VIEW) {  // Log the event.
            // create params for the event.
            val domain = dest.domain ?: "unknown"
            putString(Analytics.PARAM_SCREEN_NAME, domain)
        }
    }

    private fun showPromoToast(
        index: Int,
        delay: Long = 5_000,
    ) {
        // This function is designed to display promotional messages identified by index.
        // - An index of 0 indicates the "What's New" message.
        // - An index of 1 is used to promote the media player.
        // - An index of 2 prompts the user to buy a coffee.
        // If a message cannot be displayed for any reason, the index is incremented by 1 until the
        // maximum index is reached.
        lifecycleScope.launch {
            if (delay > 0) delay(delay) // delay at least some
            when (index) {
                // What's new
                0 -> showSnackbar(
                    R.string.what_s_new_latest,
                    duration = SnackbarDuration.Indefinite,
                    icon = Icons.Outlined.NewReleases
                )
                // Media player
                1 -> {
                    val result = snackbarHostState.showSnackbar(
                        message = resources.getText2(R.string.msg_media_player_promotion),
                        icon = Icons.Outlined.GetApp,
                        duration = SnackbarDuration.Indefinite,
                        action = resources.getText2(R.string.get),
                        accent = Color.Amber
                    )
                    if (result == SnackbarResult.ActionPerformed)
                        launchAppStore("com.prime.player")
                }
                // Buy me a coffee.
                2 -> {
                    val purchase =
                        paymaster.purchases.value.find() { it.id == Paymaster.IAP_BUY_ME_COFFEE }
                    if (purchase.purchased)
                        return@launch
                    val result = snackbarHostState.showSnackbar(
                        resources.getText2(R.string.msg_support_gallery),
                        duration = SnackbarDuration.Indefinite,
                        icon = Icons.Outlined.Coffee,
                        action = getString(R.string.fuel)
                    )
                    if (result == SnackbarResult.ActionPerformed)
                        initiatePurchaseFlow(Paymaster.IAP_BUY_ME_COFFEE)
                }
            }
        }
    }

    /** "Edit with Gallery M" (e.g. from the screenshot pop-up): straight into the crop screen. */
    private fun openCrop(intent: Intent) {
        val uri = intent.data ?: return
        lifecycleScope.launch {
            delay(200)
            navController?.navigate(com.zs.gallery.crop.RouteCrop(uri, external = true)) {
                launchSingleTop = true
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_EDIT) {
            setIntent(intent)
            if (!isAuthenticationRequired) openCrop(intent)
            else pendingEdit = intent // onResume shows the lock; unlocking opens the editor
            return
        }
        if (intent.action != Intent.ACTION_VIEW)
            return
        lifecycleScope.launch {
            // we delay it here because on resume loads lockscreen.
            // we want this to overlay over lockscreen; hence this.

            delay(200)
            navController?.navigate(RouteIntentViewer(intent.data!!, intent.type ?: "image/*")) {
                launchSingleTop = true
            }
        }
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        // Compose 1.13 beta's "cache window" prefetch crashes grids with headers while
        // scrolling (asks for row -1). Use the older, proven prefetching instead.
        runCatching {
            androidx.compose.foundation.ComposeFoundationFlags.isPreferDefaultCacheWindowOverPrefetchStrategyLazyGrid = false
            androidx.compose.foundation.ComposeFoundationFlags.isPreferDefaultCacheWindowOverPrefetchStrategyLazyList = false
        }
        super.onCreate(savedInstanceState)
        Log.d(TAG, "onCreate")
        // This is determined by checking if savedInstanceState is null.
        // If null, it's a cold start (first time launch or activity recreated from scratch)
        val isColdStart = savedInstanceState == null
        // Configure the splash screen for the app
        configSplashScreen()
        // Initialize
        if (isColdStart) {
            // Enable secure mode if required by user settings
            if (preferences[Settings.KEY_SECURE_MODE])
                window.setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE)

            // Personal build: no "what's new", Play Store or promotional popups on launch.
            // But do mention a crash from last time, so it can be reported.
            if (com.zs.gallery.common.CrashLog.consumeUnseen(this))
                android.widget.Toast.makeText(
                    this,
                    tr("Gallery M crashed last time. Details: Settings → Crash log", "Gallery M minule spadla. Podrobnosti: Nastavení → Záznam o pádech"),
                    android.widget.Toast.LENGTH_LONG
                ).show()
        }
        // Set up the window to fit the system windows
        // This setting is usually configured in the app theme, but is ensured here
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Set the content of the activity
        setContent {
            val navController = rememberNavController()
            // If the action is VIEW, load the content first, regardless
            // of whether the app is currently locked or not. This allows
            // users to view shared media directly.
            // else If authentication is required, move to the lock screen
            Home(
                when {
                    intent.action == Intent.ACTION_VIEW -> RouteIntentViewer
                    isAuthenticationRequired -> RouteLockScreen
                    else -> RouteFiles
                },
                snackbarHostState,
                navController
            )
            // Opened via "Edit with Gallery M": crop it (not when the app lock is on).
            LaunchedEffect(Unit) {
                if (isColdStart && intent.action == Intent.ACTION_EDIT) {
                    if (!isAuthenticationRequired) openCrop(intent)
                    else pendingEdit = intent
                }
            }
            // Manage lifecycle-related events and listeners
            DisposableEffect(Unit) {
                Log.d(TAG, "onCreate - DisposableEffect: $timeAppWentToBackground")
                navController.addOnDestinationChangedListener(this@MainActivity)
                // Cover the screen with lock_screen if authentication is required
                // Only remove this veil when the user authenticates
                if (isAuthenticationRequired) unlock()
                this@MainActivity.navController = navController
                onDispose {
                    navController.removeOnDestinationChangedListener(this@MainActivity)
                    this@MainActivity.navController = null
                }
            }
        }
    }
}
