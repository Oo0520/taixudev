package top.wkbin.taixu.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.delay

/**
 * 图片查看器全屏时隐藏系统栏，退出时精确还原。
 *
 * 关键约束（修全局状态栏消失）：
 * - 快照只在进入时取一次（`remember` 持有），不再随 `chromeVisible` 或 window 列表重算，
 *   否则第二次快照会取到「已隐藏」的状态，`onDispose` 就把它当成原始状态还原；
 * - 只改可见性与明暗，不直接写 `systemUiVisibility` / 不动 edge-to-edge 布局标志；
 * - 退出时按快照还原；快照缺失时兜底为「可见」，绝不把隐藏态留到查看器之外。
 */
@Composable
fun ImageViewerSystemBars(chromeVisible: Boolean, lightSystemBars: Boolean) {
    val view = LocalView.current
    val window = remember(view) { view.findHostWindow() }
    val snapshot = remember(window) { window?.snapshotSystemBars() }

    DisposableEffect(window) {
        onDispose { window?.restoreSystemBars(snapshot) }
    }

    LaunchedEffect(window, chromeVisible, lightSystemBars) {
        window ?: return@LaunchedEffect
        window.applySystemBars(visible = chromeVisible, light = lightSystemBars)
        if (chromeVisible) return@LaunchedEffect
        // 部分 ROM 首帧会重置窗口 insets，补一次让状态栏/导航栏保持隐藏
        delay(80)
        window.applySystemBars(visible = false, light = lightSystemBars)
        delay(200)
        window.applySystemBars(visible = false, light = lightSystemBars)
    }
}

private fun View.findHostWindow(): Window? = context.findActivity()?.window

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private data class SystemBarSnapshot(val barsVisible: Boolean, val lightBars: Boolean)

private fun Window.snapshotSystemBars(): SystemBarSnapshot {
    val compat = WindowCompat.getInsetsController(this, decorView)
    val visible = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        decorView.rootWindowInsets?.isVisible(WindowInsets.Type.systemBars()) ?: true
    } else {
        @Suppress("DEPRECATION")
        (decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN) == 0
    }
    return SystemBarSnapshot(barsVisible = visible, lightBars = compat.isAppearanceLightStatusBars)
}

private fun Window.applySystemBars(visible: Boolean, light: Boolean) {
    val compat = WindowCompat.getInsetsController(this, decorView)
    compat.isAppearanceLightStatusBars = light
    compat.isAppearanceLightNavigationBars = light
    if (visible) {
        compat.show(WindowInsetsCompat.Type.systemBars())
    } else {
        compat.hide(WindowInsetsCompat.Type.systemBars())
    }
}

private fun Window.restoreSystemBars(snapshot: SystemBarSnapshot?) {
    // 快照缺失（首帧前就退出）时兜底显示，宁可多一条状态栏也不能把 App 状态栏弄丢
    val visible = snapshot?.barsVisible ?: true
    val light = snapshot?.lightBars ?: isAppearanceLightStatusBar()
    val compat = WindowCompat.getInsetsController(this, decorView)
    compat.isAppearanceLightStatusBars = light
    compat.isAppearanceLightNavigationBars = light
    if (visible) {
        compat.show(WindowInsetsCompat.Type.systemBars())
    } else {
        compat.hide(WindowInsetsCompat.Type.systemBars())
    }
}

private fun Window.isAppearanceLightStatusBar(): Boolean =
    WindowCompat.getInsetsController(this, decorView).isAppearanceLightStatusBars
