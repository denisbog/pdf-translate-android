package com.denisbog.pdftranslate

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.denisbog.pdftranslate.data.DisplayMode
import com.denisbog.pdftranslate.ui.AppTheme

class MainActivity : ComponentActivity() {
    private val viewModel: PdfViewModel by viewModels()

    /** We are temporarily holding the remembered orientation from the previous run. */
    private var holdingStartupOrientation = false
    private var startupSensorMode: DisplayMode? = null
    private var rotationObserverRegistered = false

    /**
     * Only used while holding the remembered startup orientation: notices when the phone is
     * physically rotated. With auto-rotate on, control goes back to the OS. With rotation lock
     * on, it is only released when the system rotation preference already matches the held
     * layout (so nothing changes and Android can show its rotate-suggestion button), or when
     * the user changes that preference by accepting the suggestion (ContentObserver below).
     */
    private val startupOrientationWatcher by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (!holdingStartupOrientation) return
                if (orientation == ORIENTATION_UNKNOWN) return
                val mode = when (orientation) {
                    in 45..134, in 225..314 -> DisplayMode.Landscape
                    else -> DisplayMode.Portrait
                }
                val baseline = startupSensorMode
                if (baseline == null) {
                    startupSensorMode = mode
                    return
                }
                if (mode == baseline) return
                startupSensorMode = mode
                if (autoRotateEnabled()) {
                    releaseStartupOrientation()
                } else if (systemLockedOrientation() == viewModel.lastOrientation) {
                    // Unlocking will not snap the layout: the system already prefers the
                    // orientation we are showing, so Android can show its rotate-suggestion
                    // button and wait for the user to tap it.
                    releaseStartupOrientation()
                }
                // Otherwise stay held until the user rotation preference changes.
            }
        }
    }

    /** Accepting the system rotate suggestion changes Settings.System.USER_ROTATION. */
    private val userRotationObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (!holdingStartupOrientation) return
            val mode = systemLockedOrientation() ?: return
            if (mode != viewModel.lastOrientation) {
                viewModel.rememberDeviceOrientation(mode)
                releaseStartupOrientation()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Full screen: the reading surface goes edge to edge and the system bars stay hidden
        // until a swipe from the edge brings them back transiently.
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hideSystemBars()
        setContent {
            LaunchedEffect(Unit) {
                val stored = viewModel.lastOrientation
                if (stored != null) {
                    if (!autoRotateEnabled()) {
                        // If we may set the system rotation preference, point it at the
                        // remembered orientation and hand control to the OS immediately:
                        // the layout holds and Android's rotate-suggestion button works.
                        if (syncSystemRotation(stored)) {
                            useSystemOrientation()
                            return@LaunchedEffect
                        }
                        requestWriteSettingsOnce()
                    }
                    applyOrientation(stored)
                    holdingStartupOrientation = true
                    startupSensorMode = null
                    startupOrientationWatcher.enable()
                    registerRotationObserver()
                } else {
                    useSystemOrientation()
                }
            }
            AppTheme(themeMode = viewModel.themeMode) {
                PdfTranslateApp(viewModel)
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri -> viewModel.openUri(uri) }
        }
    }

    /**
     * The manifest declares these config changes, so the Activity stays alive and Compose
     * re-lays out instead of being recreated. Record the orientation the OS actually applied
     * without locking the app to it.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val mode = when (newConfig.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> DisplayMode.Landscape
            Configuration.ORIENTATION_PORTRAIT -> DisplayMode.Portrait
            else -> return
        }
        viewModel.rememberDeviceOrientation(mode)
    }

    private fun autoRotateEnabled(): Boolean = runCatching {
        Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) != 0
    }.getOrDefault(true)

    private fun systemLockedOrientation(): DisplayMode? = runCatching {
        when (Settings.System.getInt(contentResolver, Settings.System.USER_ROTATION, 0)) {
            Surface.ROTATION_90, Surface.ROTATION_270 -> DisplayMode.Landscape
            else -> DisplayMode.Portrait
        }
    }.getOrNull()

    private fun rotationFor(mode: DisplayMode): Int = when (mode) {
        DisplayMode.Landscape -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }

    /** Mirror [mode] into the system rotation preference when we have Modify-system-settings. */
    private fun syncSystemRotation(mode: DisplayMode): Boolean = runCatching {
        if (!Settings.System.canWrite(this)) return false
        Settings.System.putInt(contentResolver, Settings.System.USER_ROTATION, rotationFor(mode))
        true
    }.getOrDefault(false)

    /** Ask once for Modify-system-settings so the remembered rotation can mirror the OS. */
    private fun requestWriteSettingsOnce() {
        if (runCatching { Settings.System.canWrite(this) }.getOrDefault(false)) return
        val prefs = getSharedPreferences("pdf_translate", MODE_PRIVATE)
        if (prefs.getBoolean("asked_write_settings", false)) return
        prefs.edit().putBoolean("asked_write_settings", true).apply()
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName"),
                ),
            )
        }
    }

    private fun registerRotationObserver() {
        if (rotationObserverRegistered) return
        contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.USER_ROTATION),
            false,
            userRotationObserver,
        )
        rotationObserverRegistered = true
    }

    private fun unregisterRotationObserver() {
        if (!rotationObserverRegistered) return
        contentResolver.unregisterContentObserver(userRotationObserver)
        rotationObserverRegistered = false
    }

    private fun releaseStartupOrientation() {
        if (!holdingStartupOrientation) return
        holdingStartupOrientation = false
        startupOrientationWatcher.disable()
        unregisterRotationObserver()
        useSystemOrientation()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (holdingStartupOrientation) {
            val stored = viewModel.lastOrientation
            if (!autoRotateEnabled() && stored != null && syncSystemRotation(stored)) {
                releaseStartupOrientation()
                return
            }
            startupOrientationWatcher.enable()
            registerRotationObserver()
        }
    }

    override fun onPause() {
        startupOrientationWatcher.disable()
        unregisterRotationObserver()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun applyOrientation(mode: DisplayMode) {
        val target = when (mode) {
            DisplayMode.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            DisplayMode.Landscape -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> return
        }
        if (requestedOrientation != target) requestedOrientation = target
    }

    private fun useSystemOrientation() {
        if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}
