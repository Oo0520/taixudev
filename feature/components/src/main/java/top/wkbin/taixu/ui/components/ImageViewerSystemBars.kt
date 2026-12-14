package top.wkbin.taixu.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay

/**
 * 全屏看图接管系统栏。
 *
 * 关键点：看图是平台 Dialog，系统栏挂在**它自己的 window** 上，所以
 * 1. 走 `window.insetsController`（API 30+）直接操作，不用 WindowCompat+decorView 的间接路径；
 * 2. 同时补 `FLAG_FULLSCREEN` 与旧版 `systemUiVisibility`（ColorOS 等 ROM 只认其中之一）；
 * 3. Activity 的 window 也一并处理，避免 Dialog 关闭瞬间状态栏闪烁；
 * 4. 首帧后再补一次（部分 ROM 会在 window attach 时把状态栏顶回来）。
 */
@Composable
internal fun ImageViewerSystemBars(chromeVisible: Boolean, lightSystemBars: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val activityWindow = remember(context) { context.findActivity()?.window }
    val dialogWindow = remember(view) { (view.parent as? DialogWindowProvider)?.window }
    val windows = remember(activityWindow, dialogWindow) {
        listOfNotNull(dialogWindow, activityWindow).distinct()
    }
    if (windows.isEmpty()) return

    DisposableEffect(windows, chromeVisible, lightSystemBars) {
        windows.forEach { window -> window.applySystemBars(visible = chromeVisible, light = lightSystemBars) }
        onDispose { windows.forEach { window -> window.applySystemBars(visible = true, light = lightSystemBars) } }
    }

    // ROM 在 window attach / 首帧后会重画状态栏，补一次
    LaunchedEffect(windows, chromeVisible) {
        if (chromeVisible) return@LaunchedEffect
        delay(80)
        windows.forEach { window -> window.applySystemBars(visible = false, light = lightSystemBars) }
        delay(200)
        windows.forEach { window -> window.applySystemBars(visible = false, light = lightSystemBars) }
    }
}

private fun Window.applySystemBars(visible: Boolean, light: Boolean) {
    val compat = WindowCompat.getInsetsController(this, decorView)
    compat.isAppearanceLightStatusBars = light
    compat.isAppearanceLightNavigationBars = light
    val controller = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) insetsController else null

    if (visible) {
        clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        controller?.show(WindowInsets.Type.systemBars())
        compat.show(WindowInsetsCompat.Type.systemBars())
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    } else {
        addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        controller?.systemBarsBehavior =
            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsets.Type.systemBars())
        compat.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        compat.hide(WindowInsetsCompat.Type.systemBars())
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
