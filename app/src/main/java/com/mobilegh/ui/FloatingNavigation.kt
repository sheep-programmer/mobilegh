package com.mobilegh.ui

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.ConnectivityBanner
import com.mobilegh.ui.theme.Gh

internal val LocalFloatingNavigationHeight = compositionLocalOf { 0.dp }

@Composable
internal fun PaddingValues.aboveNavigation(): PaddingValues {
    val extra = LocalFloatingNavigationHeight.current
    if (extra == 0.dp) return this
    return remember(this, extra) {
        object : PaddingValues by this@aboveNavigation {
            override fun calculateBottomPadding() = this@aboveNavigation.calculateBottomPadding() + extra
        }
    }
}

private val glassGap = 10.dp

@Composable
internal fun FloatingTabLayout(nav: Navigator, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density) > 0
    val backdrop = if (Build.VERSION.SDK_INT >= 31 && !keyboard) rememberGraphicsLayer() else null
    val insets = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
    val initial = insets.asPaddingValues().calculateBottomPadding() + 84.dp
    var reserved by remember(density, keyboard) { mutableStateOf(if (keyboard) 0.dp else initial) }

    Box(Modifier.fillMaxSize().background(Gh.c.canvas)) {
        CompositionLocalProvider(LocalFloatingNavigationHeight provides reserved) {
            Box(
                Modifier.fillMaxSize().consumeWindowInsets(insets)
                    .then(if (backdrop == null) Modifier else Modifier.drawWithContent {
                        // Keep the page in a display list. The glass can sample it without a bitmap readback.
                        backdrop.record { this@drawWithContent.drawContent() }
                        drawLayer(backdrop)
                    }),
            ) { content() }
        }
        if (!keyboard) {
            Column(
                Modifier.align(Alignment.BottomCenter).onSizeChanged {
                    reserved = with(density) { it.height.toDp() }
                },
            ) {
                ConnectivityBanner()
                RootNavigationBar(nav, floating = true, backdrop = backdrop)
            }
        }
    }
}

@Composable
internal fun NavigationGlass(backdrop: GraphicsLayer?, content: @Composable () -> Unit) {
    val g = Gh.c
    val density = LocalDensity.current
    val bottom = WindowInsets.navigationBars.getBottom(density) + with(density) { glassGap.roundToPx() }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val effect = remember(bounds, density, backdrop) {
        if (Build.VERSION.SDK_INT >= 31 && backdrop != null && bounds != IntSize.Zero) {
            navigationEffect(bounds, density.density)
        } else null
    }
    val tint = if (effect == null) 0.90f else if (g.dark) 0.68f else 0.58f
    val shine = Color.White.copy(alpha = if (g.dark) 0.31f else 0.93f)
    val edge = Brush.verticalGradient(listOf(shine, g.border.copy(alpha = 0.42f), shine.copy(alpha = 0.28f)))
    Box(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = glassGap),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().testTag("floating-navigation")
                .onSizeChanged { bounds = it }.shadow(10.dp, CircleShape).clip(CircleShape)
                .border(1.dp, edge, CircleShape),
        ) {
            // The offscreen effect is limited to the bar, leaving icons and labels crisp.
            if (effect != null && backdrop != null) {
                Box(Modifier.matchParentSize().graphicsLayer { renderEffect = effect; clip = true }.drawBehind {
                    translate((size.width - backdrop.size.width) / 2f, size.height + bottom - backdrop.size.height) {
                        drawLayer(backdrop)
                    }
                })
            }
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(
                g.canvas.copy(alpha = tint + 0.06f), g.canvas.copy(alpha = tint - 0.05f),
                g.canvas.copy(alpha = tint),
            ))).padding(4.dp)) { content() }
        }
    }
}

@RequiresApi(31)
private fun navigationEffect(bounds: IntSize, density: Float): RenderEffect {
    val blur = android.graphics.RenderEffect.createBlurEffect(6f * density, 6f * density, android.graphics.Shader.TileMode.CLAMP)
    val effect = if (Build.VERSION.SDK_INT >= 33) {
        runCatching { refractEdges(bounds, blur) }.getOrDefault(blur)
    } else blur
    return effect.asComposeRenderEffect()
}

@RequiresApi(33)
private fun refractEdges(bounds: IntSize, blur: android.graphics.RenderEffect): android.graphics.RenderEffect {
    val shader = android.graphics.RuntimeShader(
        """
        uniform shader scene;
        uniform float2 halfSize;
        half4 main(float2 p) {
            float r = halfSize.y;
            float2 q = p - halfSize;
            float2 n = q - float2(clamp(q.x, r - halfSize.x, halfSize.x - r), 0.0);
            float t = smoothstep(0.55, 1.0, length(n) / r);
            return scene.eval(p - n * (0.19 * t * t));
        }
        """.trimIndent(),
    )
    shader.setFloatUniform("halfSize", bounds.width / 2f, bounds.height / 2f)
    return android.graphics.RenderEffect.createChainEffect(
        android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "scene"), blur,
    )
}
