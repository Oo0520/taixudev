package top.wkbin.taixu.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import top.wkbin.taixu.feature.components.R
import top.wkbin.taixu.ui.miuix.RuntimeTheme
import top.yukonga.miuix.kmp.basic.Text

/**
 * 全屏看图的顶部 chrome：状态栏高度铺不透明实色（系统栏不响应隐藏时图标也不浮在图上），
 * 其下 56dp 工具栏用主题色渐变渐隐；左侧返回，右侧调用方动作。
 *
 * 亮/暗主题自动跟随（`surface` / `onSurface`），按钮统一走 [RuntimeRoundIconButton]。
 */
@Composable
internal fun ViewerTopChrome(
    chromeVisible: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    counterText: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val chromeAlpha by animateFloatAsState(
        targetValue = if (chromeVisible) 1f else 0f,
        label = "viewerChrome",
    )
    val chromeSurface = RuntimeTheme.colorScheme.surface
    val chromeContent = RuntimeTheme.colorScheme.onSurface
    // chrome 隐藏时背景是纯黑图片，状态栏色条跟随变黑，避免亮色主题下一条突兀的浅色带
    val statusBandColor by animateColorAsState(
        targetValue = if (chromeVisible) chromeSurface else Color.Black,
        label = "viewerStatusBand",
    )
    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier = modifier.fillMaxWidth()) {
        // 状态栏高度常驻实色，避免系统栏图标浮在图片上
        Box(
            Modifier
                .fillMaxWidth()
                .height(statusBarHeight)
                .background(statusBandColor),
        )

        if (chromeAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(statusBarHeight + 72.dp)
                    .graphicsLayer { alpha = chromeAlpha }
                    .background(
                        Brush.verticalGradient(
                            0f to chromeSurface,
                            0.62f to chromeSurface.copy(alpha = 0.86f),
                            1f to Color.Transparent,
                        ),
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = statusBarHeight)
                        .height(56.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RuntimeRoundIconButton(
                            icon = RuntimeIconName.Back,
                            contentDescription = stringResource(R.string.components_back),
                            onClick = onBack,
                            fill = chromeSurface,
                            iconTint = chromeContent,
                        )
                        Spacer(Modifier.weight(1f))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            content = actions,
                        )
                    }
                    // 计数严格居中：不受左右按钮宽度影响
                    if (counterText != null) {
                        Text(
                            text = counterText,
                            color = chromeContent,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(CircleShape)
                                .background(chromeSurface.copy(alpha = 0.72f))
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
            }
        }
            }
        }
    }
