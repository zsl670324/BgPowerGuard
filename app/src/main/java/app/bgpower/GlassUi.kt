package app.bgpower

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.styropyr0.prismal.PrismalBackdrop
import com.styropyr0.prismal.PrismalGlassSurface
import com.styropyr0.prismal.components.PrismalGlassButton
import com.styropyr0.prismal.shapes.PrismalRoundedRectangle

private val CardRadius = 22.dp

/** 供玻璃折射的底层：动态取色渐变 + 柔光团，浅色/深色模式自动适配 */
@Composable
fun GlassBackground(modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .background(
                Brush.verticalGradient(
                    listOf(cs.background, cs.primaryContainer, cs.tertiaryContainer)
                )
            )
            .drawBehind {
                fun blob(color: Color, cx: Float, cy: Float, r: Float) = drawCircle(
                    Brush.radialGradient(
                        listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0f)),
                        Offset(size.width * cx, size.height * cy),
                        r
                    ),
                    radius = r,
                    center = Offset(size.width * cx, size.height * cy)
                )
                blob(cs.primary, 0.12f, 0.10f, size.width * 0.72f)
                blob(cs.tertiary, 0.88f, 0.38f, size.width * 0.62f)
                blob(cs.secondary, 0.22f, 0.82f, size.width * 0.78f)
            }
    )
}

/** 液态玻璃卡片：折射背景层，tint 跟随主题 surface，浅色/深色均保持通透 */
@Composable
fun GlassCard(
    backdrop: PrismalBackdrop,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    PrismalGlassSurface(
        backdrop = backdrop,
        shape = { PrismalRoundedRectangle(CardRadius) },
        onClick = onClick,
        tint = tint,
        tintAlpha = 0.20f,
        blurRadius = 8.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp),
            content = content
        )
    }
}

/** 与液态玻璃融合的半透明小标签：浅色/深色均不突兀 */
@Composable
fun GlassChip(
    text: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit = 10.sp,
    modifier: Modifier = Modifier
) {
    val dark = isSystemInDarkTheme()
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.12f else 0.28f),
        border = BorderStroke(
            0.8.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = if (dark) 0.18f else 0.24f)
        ),
        modifier = modifier
    ) {
        Text(
            text,
            fontSize = fontSize,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1
        )
    }
}

/** 液态玻璃按钮；禁用时使用低对比度普通文本，避免误触 */
@Composable
fun GlassActionButton(
    text: String,
    backdrop: PrismalBackdrop,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    if (enabled) {
        PrismalGlassButton(
            onClick = onClick,
            backdrop = backdrop,
            modifier = modifier
        ) { Text(text) }
    } else {
        androidx.compose.material3.TextButton(onClick = {}, enabled = false, modifier = modifier) {
            Text(text)
        }
    }
}
