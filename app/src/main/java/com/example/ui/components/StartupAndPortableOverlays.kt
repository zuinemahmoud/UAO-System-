package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.prefs.AppExperienceTier
import com.example.data.prefs.SimpleAiQuickOption
import com.example.data.prefs.UaoPreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Centralized, predictable startup timing constants.
 * Keeps the minimalist UAOSystem / MFTH Studio splash graceful on every launch,
 * followed by a brief pause before the interactive startup chooser appears.
 */
object StartupTiming {
    const val SPLASH_DELAY_NORMAL_MS = 2400L
    const val SPLASH_DELAY_REDUCED_MS = 1000L
    const val LAUNCH_CHOOSER_DELAY_MS = 350L

    fun splashDurationMs(reducedMotion: Boolean): Long =
        if (reducedMotion) SPLASH_DELAY_REDUCED_MS else SPLASH_DELAY_NORMAL_MS
}

@Composable
fun PentagramEmblem(
    modifier: Modifier = Modifier,
    strokeColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(0xFFFF7A00),
    secondaryColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(0xFFFFB74D),
    drawProgress: Float = 1f,
    reducedMotion: Boolean = false
) {
    val breathingAlpha = if (reducedMotion) {
        0.18f
    } else {
        val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "pentagram_glow")
        infinite.animateFloat(
            initialValue = 0.12f,
            targetValue = 0.32f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
            ),
            label = "pentagram_glow_alpha"
        ).value
    }

    val starProgress = ((drawProgress - 0.10f) / 0.90f).coerceIn(0f, 1f)
    val circleProgress = (drawProgress / 0.75f).coerceIn(0f, 1f)
    val detailAlpha = ((drawProgress - 0.45f) / 0.55f).coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .testTag("splash_pentagram_logo")
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outerR = size.minDimension * 0.47f
        val innerR = outerR * 0.88f
        val strokePx = 1.6.dp.toPx()
        val thinStrokePx = 0.8.dp.toPx()

        // Whisper-quiet warm neon orange ambient glow behind the emblem
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    strokeColor.copy(alpha = breathingAlpha * 1.25f),
                    secondaryColor.copy(alpha = breathingAlpha * 0.50f),
                    androidx.compose.ui.graphics.Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = size.minDimension * 0.60f
            ),
            radius = size.minDimension * 0.60f,
            center = Offset(cx, cy)
        )

        // Outer hairline ring (self-drawing)
        drawArc(
            color = strokeColor.copy(alpha = 0.38f),
            startAngle = -90f,
            sweepAngle = 360f * circleProgress,
            useCenter = false,
            topLeft = Offset(cx - outerR, cy - outerR),
            size = androidx.compose.ui.geometry.Size(outerR * 2f, outerR * 2f),
            style = Stroke(width = thinStrokePx, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        )

        // Inner precision ring holding the 5 vertices
        drawArc(
            color = strokeColor.copy(alpha = 0.82f),
            startAngle = -90f,
            sweepAngle = 360f * circleProgress,
            useCenter = false,
            topLeft = Offset(cx - innerR, cy - innerR),
            size = androidx.compose.ui.geometry.Size(innerR * 2f, innerR * 2f),
            style = Stroke(width = strokePx * 0.95f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        )

        // Exact regular pentagon vertices (apex at -90°)
        val vertices = Array(5) { idx ->
            val angle = -Math.PI / 2.0 + idx * (2.0 * Math.PI / 5.0)
            Offset(
                x = cx + (innerR * kotlin.math.cos(angle)).toFloat(),
                y = cy + (innerR * kotlin.math.sin(angle)).toFloat()
            )
        }

        // Unicursal pentagram order: 0 -> 2 -> 4 -> 1 -> 3 -> 0
        val order = intArrayOf(0, 2, 4, 1, 3, 0)
        val scaled = starProgress * 5f
        for (edge in 0 until 5) {
            val edgeProgress = (scaled - edge).coerceIn(0f, 1f)
            if (edgeProgress <= 0f) continue
            val p1 = vertices[order[edge]]
            val p2 = vertices[order[edge + 1]]
            val end = Offset(
                x = p1.x + (p2.x - p1.x) * edgeProgress,
                y = p1.y + (p2.y - p1.y) * edgeProgress
            )
            drawLine(
                color = strokeColor.copy(alpha = 0.96f),
                start = p1,
                end = end,
                strokeWidth = strokePx,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        }

        // Delicate micro-nodes at the 5 vertices
        if (detailAlpha > 0f) {
            for (v in vertices) {
                drawCircle(
                    color = secondaryColor.copy(alpha = 0.90f * detailAlpha),
                    radius = 2.0.dp.toPx(),
                    center = v
                )
            }
        }

        // Adorable, stylish, benevolent steamed bao bun centered in the orange pentagram
        val baoProgress = ((drawProgress - 0.22f) / 0.78f).coerceIn(0f, 1f)
        if (baoProgress > 0f) {
            val baoW = innerR * 0.68f * baoProgress
            val baoH = innerR * 0.54f * baoProgress
            val baoTop = cy - baoH * 0.38f
            val baoBottom = cy + baoH * 0.62f

            // Soft warm culinary halo behind the bao bun
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        androidx.compose.ui.graphics.Color(0xFFFFB049).copy(alpha = 0.38f * baoProgress),
                        strokeColor.copy(alpha = 0.16f * baoProgress),
                        androidx.compose.ui.graphics.Color.Transparent
                    ),
                    center = Offset(cx, cy + baoH * 0.12f),
                    radius = baoW * 1.35f
                ),
                radius = baoW * 1.35f,
                center = Offset(cx, cy + baoH * 0.12f)
            )

            // Steamed bun body path: rounded dome with gathers at apex and soft flat-curved base
            val baoPath = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx, baoTop)
                cubicTo(cx + baoW * 0.35f, baoTop, cx + baoW * 0.56f, cy - baoH * 0.05f, cx + baoW * 0.53f, cy + baoH * 0.32f)
                cubicTo(cx + baoW * 0.42f, baoBottom, cx - baoW * 0.42f, baoBottom, cx - baoW * 0.53f, cy + baoH * 0.32f)
                cubicTo(cx - baoW * 0.56f, cy - baoH * 0.05f, cx - baoW * 0.35f, baoTop, cx, baoTop)
                close()
            }

            // Fill with warm creamy ivory gradient
            drawPath(
                path = baoPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        androidx.compose.ui.graphics.Color(0xFFFFFDF8).copy(alpha = baoProgress),
                        androidx.compose.ui.graphics.Color(0xFFFFF5E6).copy(alpha = baoProgress),
                        androidx.compose.ui.graphics.Color(0xFFFFE7CC).copy(alpha = baoProgress)
                    ),
                    startY = baoTop,
                    endY = baoBottom
                )
            )

            // Delicate warm amber outline
            drawPath(
                path = baoPath,
                color = androidx.compose.ui.graphics.Color(0xFFFF9500).copy(alpha = 0.88f * baoProgress),
                style = Stroke(
                    width = 1.3.dp.toPx(),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round
                )
            )

            // Top traditional pleat gathers (steamed bun folds)
            val pleatColor = androidx.compose.ui.graphics.Color(0xFFE5881E).copy(alpha = 0.72f * baoProgress)
            val pleatWidth = 0.95.dp.toPx()
            drawLine(
                color = pleatColor,
                start = Offset(cx, baoTop),
                end = Offset(cx, baoTop + baoH * 0.22f),
                strokeWidth = pleatWidth,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawLine(
                color = pleatColor,
                start = Offset(cx, baoTop),
                end = Offset(cx - baoW * 0.17f, baoTop + baoH * 0.18f),
                strokeWidth = pleatWidth,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawLine(
                color = pleatColor,
                start = Offset(cx, baoTop),
                end = Offset(cx + baoW * 0.17f, baoTop + baoH * 0.18f),
                strokeWidth = pleatWidth,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )

            // Rosy benevolent cheeks
            val cheekR = baoW * 0.09f
            val cheekY = cy + baoH * 0.20f
            drawCircle(
                color = androidx.compose.ui.graphics.Color(0xFFFF7043).copy(alpha = 0.45f * baoProgress),
                radius = cheekR,
                center = Offset(cx - baoW * 0.30f, cheekY)
            )
            drawCircle(
                color = androidx.compose.ui.graphics.Color(0xFFFF7043).copy(alpha = 0.45f * baoProgress),
                radius = cheekR,
                center = Offset(cx + baoW * 0.30f, cheekY)
            )

            // Kind benevolent smiling closed eyes (^ ^ arc curves)
            val eyeR = baoW * 0.075f
            val eyeY = cy + baoH * 0.08f
            val eyeWidth = 1.25.dp.toPx()
            val eyeColor = androidx.compose.ui.graphics.Color(0xFF2C1908).copy(alpha = 0.92f * baoProgress)

            drawArc(
                color = eyeColor,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - baoW * 0.22f - eyeR, eyeY - eyeR),
                size = androidx.compose.ui.geometry.Size(eyeR * 2f, eyeR * 1.5f),
                style = Stroke(width = eyeWidth, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )
            drawArc(
                color = eyeColor,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx + baoW * 0.22f - eyeR, eyeY - eyeR),
                size = androidx.compose.ui.geometry.Size(eyeR * 2f, eyeR * 1.5f),
                style = Stroke(width = eyeWidth, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )

            // Sweet gentle benevolent smile
            val mouthW = baoW * 0.14f
            val mouthH = baoH * 0.09f
            val mouthY = cy + baoH * 0.24f
            drawArc(
                color = eyeColor,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - mouthW / 2f, mouthY - mouthH / 2f),
                size = androidx.compose.ui.geometry.Size(mouthW, mouthH),
                style = Stroke(width = eyeWidth, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )
        }
    }
}

@Composable
fun MfthSplashOverlay(
    visible: Boolean,
    reducedMotion: Boolean,
    onFinished: () -> Unit
) {
    val totalMs = StartupTiming.splashDurationMs(reducedMotion)
    var stage1 by remember { mutableStateOf(false) }
    var stage2 by remember { mutableStateOf(false) }
    var readyToEnter by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    val emblemDraw = remember { Animatable(if (reducedMotion) 1f else 0f) }

    LaunchedEffect(visible, reducedMotion) {
        if (!visible) {
            readyToEnter = false
            return@LaunchedEffect
        }
        readyToEnter = false
        progress.snapTo(0f)
        emblemDraw.snapTo(if (reducedMotion) 1f else 0f)
        stage1 = true
        val progressJob = launch {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = totalMs.toInt(), easing = LinearEasing)
            )
        }
        val drawJob = launch {
            if (!reducedMotion) {
                emblemDraw.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = (totalMs * 0.72f).toInt().coerceAtLeast(600), easing = FastOutSlowInEasing)
                )
            }
        }
        delay(if (reducedMotion) 100L else 480L)
        stage2 = true
        drawJob.join()
        progressJob.join()
        // Intentionally stay visible until user taps to read MFTH Studio info
        readyToEnter = true
    }

    val logoScale by animateFloatAsState(
        targetValue = if (stage1 || reducedMotion) 1f else 0.94f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 720, easing = FastOutSlowInEasing),
        label = "splash_logo_scale"
    )
    val logoAlpha by animateFloatAsState(
        targetValue = if (stage1 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 640, easing = FastOutSlowInEasing),
        label = "splash_logo_alpha"
    )
    val subtitleAlpha by animateFloatAsState(
        targetValue = if (stage2 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 680, easing = FastOutSlowInEasing),
        label = "splash_subtitle_alpha"
    )
    val ruleWidthFraction by animateFloatAsState(
        targetValue = if (stage2 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 720, easing = FastOutSlowInEasing),
        label = "splash_rule_fraction"
    )
    val enterButtonAlpha by animateFloatAsState(
        targetValue = if (readyToEnter) 1f else 0.32f,
        animationSpec = tween(durationMillis = if (reducedMotion) 140 else 480, easing = FastOutSlowInEasing),
        label = "splash_enter_alpha"
    )

    val bgColor = MaterialTheme.colorScheme.background
    val onBgColor = MaterialTheme.colorScheme.onBackground
    val primaryOrange = androidx.compose.ui.graphics.Color(0xFFFF7A00)
    val secondaryAmber = androidx.compose.ui.graphics.Color(0xFFFFB74D)
    val outlineColor = MaterialTheme.colorScheme.outlineVariant

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(220)),
        exit = fadeOut(animationSpec = tween(420))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgColor)
                .clickable(onClick = onFinished)
                .testTag("mfth_splash_overlay")
        ) {
            // Calm, architectural luxury vignette: delicate warm orange/amber radial aura
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height * 0.40f)
                val radius = size.maxDimension * 0.54f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primaryOrange.copy(alpha = 0.11f * logoAlpha),
                            secondaryAmber.copy(alpha = 0.04f * subtitleAlpha),
                            bgColor.copy(alpha = 0f)
                        ),
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center
                )
            }

            // Center minimalist editorial lockup: Orange Pentagram + Bao + UAOSystem + Hairline + MFTH Studio
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 40.dp)
                    .offset(y = (-28).dp)
            ) {
                PentagramEmblem(
                    strokeColor = primaryOrange,
                    secondaryColor = secondaryAmber,
                    drawProgress = emblemDraw.value,
                    reducedMotion = reducedMotion,
                    modifier = Modifier
                        .size(118.dp)
                        .scale(logoScale)
                        .alpha(logoAlpha)
                )

                Spacer(Modifier.height(30.dp))

                Text(
                    text = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.SemiBold,
                                color = onBgColor,
                                letterSpacing = 8.sp
                            )
                        ) {
                            append("UAO")
                        }
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.ExtraLight,
                                color = primaryOrange,
                                letterSpacing = 7.sp
                            )
                        ) {
                            append("SYSTEM")
                        }
                    },
                    fontSize = 25.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .scale(logoScale)
                        .alpha(logoAlpha)
                        .testTag("splash_brand_uaosystem")
                )

                Spacer(Modifier.height(18.dp))

                Box(
                    modifier = Modifier
                        .width(72.dp)
                        .height(0.8.dp)
                        .background(outlineColor.copy(alpha = 0.20f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(ruleWidthFraction)
                            .height(0.8.dp)
                            .background(primaryOrange.copy(alpha = 0.85f))
                    )
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    text = "MFTH STUDIO",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = 6.sp,
                    color = onBgColor.copy(alpha = 0.74f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .alpha(subtitleAlpha)
                        .testTag("splash_brand_mfth")
                )

                Spacer(Modifier.height(36.dp))

                // Classy minimalist tap-to-enter pill
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.alpha(enterButtonAlpha)
                ) {
                    Surface(
                        onClick = onFinished,
                        shape = RoundedCornerShape(999.dp),
                        color = primaryOrange.copy(alpha = if (readyToEnter) 0.10f else 0.04f),
                        border = BorderStroke(
                            width = 0.9.dp,
                            color = primaryOrange.copy(alpha = if (readyToEnter) 0.75f else 0.28f)
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("splash_enter_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp)
                        ) {
                            AnimatedPulseDot(
                                color = primaryOrange,
                                size = 6.dp
                            )
                            Text(
                                text = "ENTRER",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 3.6.sp,
                                color = onBgColor.copy(alpha = 0.95f)
                            )
                        }
                    }
                    Text(
                        text = if (readyToEnter) "Toucher pour entrer" else "Initialisation…",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        letterSpacing = 1.4.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Quiet editorial footer: minimalist credits & hairline progress rule
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 28.dp, vertical = 28.dp)
                    .alpha(subtitleAlpha)
                    .testTag("splash_credits_block")
            ) {
                Text(
                    text = "MUSIC FROM THE HEART",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                    letterSpacing = 3.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Developed by MFTH Studio",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.8.sp,
                    color = onBgColor.copy(alpha = 0.78f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("splash_credit_developer")
                )
                Text(
                    text = "Founder: Mahmoud Zuine · Made in Morocco",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    letterSpacing = 0.6.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("splash_credit_founder")
                )
                // Preserve dedicated origin tag unobtrusively
                Spacer(Modifier.height(0.dp).testTag("splash_credit_origin"))
                Text(
                    text = "© 2010–2026 MFTH Studio. All rights reserved.",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                    letterSpacing = 0.4.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("splash_credit_copyright")
                )
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .width(88.dp)
                        .height(1.5.dp)
                        .clip(CircleShape)
                        .background(outlineColor.copy(alpha = 0.22f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                            .height(1.5.dp)
                            .clip(CircleShape)
                            .background(primaryOrange.copy(alpha = 0.85f))
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FirstLaunchOnboardingDialog(
    initialPrefs: UaoPreferences,
    onComplete: (
        userName: String,
        studio: String,
        tier: AppExperienceTier,
        ecoPower: Boolean,
        simpleOptions: Set<SimpleAiQuickOption>,
        showBottomBarInSimple: Boolean
    ) -> Unit,
    onSkipWithDefaults: () -> Unit
) {
    var userName by remember(initialPrefs.setupUserName) { mutableStateOf(initialPrefs.setupUserName) }
    var studio by remember(initialPrefs.setupStudio) { mutableStateOf(initialPrefs.setupStudio) }
    var selectedTier by remember(initialPrefs.appExperienceTier) {
        mutableStateOf(AppExperienceTier.fromId(initialPrefs.appExperienceTier))
    }
    var ecoPower by remember(initialPrefs.ecoPowerMode) { mutableStateOf(initialPrefs.ecoPowerMode) }
    var selectedSimpleOptions by remember(initialPrefs.simpleAiOptionsCsv) {
        mutableStateOf(SimpleAiQuickOption.parseSet(initialPrefs.simpleAiOptionsCsv))
    }
    var showBottomBarInSimple by remember(initialPrefs.simpleShowBottomBar) {
        mutableStateOf(initialPrefs.simpleShowBottomBar)
    }
    var showIdentityFields by remember {
        mutableStateOf(initialPrefs.setupUserName.isBlank() && initialPrefs.setupStudio.isBlank() && !initialPrefs.setupCompleted)
    }

    AlertDialog(
        onDismissRequest = onSkipWithDefaults,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "UAOSystem · MFTH Studio",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 2.sp,
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Choisissez votre studio",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Interface interactive au démarrage · modifiable à tout moment",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Interactive Mode Selector Cards
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StartupModeCard(
                        title = "Simple IA",
                        subtitle = "Assistant + options rapides",
                        icon = Icons.Default.AutoAwesome,
                        selected = selectedTier == AppExperienceTier.SIMPLE,
                        onClick = { selectedTier = AppExperienceTier.SIMPLE },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("onboarding_tier_simple")
                    )
                    StartupModeCard(
                        title = "Expert",
                        subtitle = "26 modules & Studio",
                        icon = Icons.Default.Tune,
                        selected = selectedTier == AppExperienceTier.EXPERT,
                        onClick = { selectedTier = AppExperienceTier.EXPERT },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("onboarding_tier_expert")
                    )
                }

                // Dynamic Simple IA options panel — revealed immediately when Simple IA is picked
                AnimatedVisibility(
                    visible = selectedTier == AppExperienceTier.SIMPLE,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("onboarding_simple_options_panel")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Options à ajouter à l'accueil Simple IA",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = {
                                        selectedSimpleOptions = if (selectedSimpleOptions.size == SimpleAiQuickOption.entries.size) {
                                            SimpleAiQuickOption.defaultSet()
                                        } else {
                                            SimpleAiQuickOption.entries.toSet()
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        if (selectedSimpleOptions.size == SimpleAiQuickOption.entries.size) "Essentiel" else "Tout",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SimpleAiQuickOption.entries.forEach { opt ->
                                    val checked = opt in selectedSimpleOptions
                                    FilterChip(
                                        selected = checked,
                                        onClick = {
                                            selectedSimpleOptions = if (checked) {
                                                selectedSimpleOptions - opt
                                            } else {
                                                selectedSimpleOptions + opt
                                            }
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = simpleOptionIcon(opt),
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = opt.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
                                            )
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("onboarding_simple_opt_${opt.name.lowercase()}")
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showBottomBarInSimple = !showBottomBarInSimple }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "Afficher la barre de navigation en bas",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Accès direct Bibliothèque, Modules, Rapports & Réglages",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = showBottomBarInSimple,
                                    onCheckedChange = { showBottomBarInSimple = it },
                                    modifier = Modifier.testTag("onboarding_simple_bottom_bar_switch")
                                )
                            }
                        }
                    }
                }

                // Eco mode compact toggle
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.BatterySaver,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Mode Éco & Basse RAM",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Splash plus court (1 s) & charge réduite.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = ecoPower,
                            onCheckedChange = { ecoPower = it },
                            modifier = Modifier.testTag("onboarding_eco_switch")
                        )
                    }
                }

                // Optional collapsible studio identity section
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { showIdentityFields = !showIdentityFields }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Identité Studio (optionnel)",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val summary = listOf(userName, studio).filter { it.isNotBlank() }.joinToString(" · ")
                                if (summary.isNotBlank() && !showIdentityFields) {
                                    Text(
                                        text = summary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (showIdentityFields) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (showIdentityFields) "Réduire l'identité" else "Modifier l'identité"
                            )
                        }
                        AnimatedVisibility(visible = showIdentityFields) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = userName,
                                    onValueChange = { userName = it },
                                    label = { Text("Artiste ou Ingénieur") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("onboarding_username_input")
                                )
                                OutlinedTextField(
                                    value = studio,
                                    onValueChange = { studio = it },
                                    label = { Text("Nom du Studio / Label") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("onboarding_studio_input")
                                )
                            }
                        }
                    }
                }

                // Subtle studio attribution inside the interactive intro dialog
                Text(
                    text = "Developed by MFTH Studio · Founder: Mahmoud Zuine\nMade in Morocco · © 2010–2026 MFTH Studio. All rights reserved.",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 14.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.76f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .testTag("onboarding_credits_footer")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onComplete(
                        userName,
                        studio,
                        selectedTier,
                        ecoPower,
                        selectedSimpleOptions,
                        showBottomBarInSimple
                    )
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_confirm_button")
            ) {
                Text(if (selectedTier == AppExperienceTier.SIMPLE) "Ouvrir Simple IA" else "Ouvrir Studio")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onSkipWithDefaults,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_skip_button")
            ) {
                Text("Passer")
            }
        }
    )
}

@Composable
private fun StartupModeCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = if (selected) 1.6.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.heightIn(min = 84.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Sélectionné",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun simpleOptionIcon(option: SimpleAiQuickOption): ImageVector = when (option) {
    SimpleAiQuickOption.AUTO_HQ -> Icons.Default.HighQuality
    SimpleAiQuickOption.VOICE_AI -> Icons.Default.Mic
    SimpleAiQuickOption.LIBRARY_OUTPUT -> Icons.Default.LibraryMusic
    SimpleAiQuickOption.AI_MODELS -> Icons.Default.Hub
    SimpleAiQuickOption.QUICK_EXPORT -> Icons.Default.FileDownload
    SimpleAiQuickOption.STUDIO_TOOLS -> Icons.Default.Widgets
}
