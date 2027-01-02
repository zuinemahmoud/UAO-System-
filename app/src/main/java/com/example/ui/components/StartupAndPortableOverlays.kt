package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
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
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.prefs.AppExperienceTier
import com.example.data.prefs.SimpleAiQuickOption
import com.example.data.prefs.UaoPreferences
import com.example.ui.screens.UAO_SPLASH_TIPS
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

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.testTag("splash_pentagram_logo")
    ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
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

    }

    }
}

@Composable
fun MfthSplashOverlay(
    visible: Boolean,
    reducedMotion: Boolean,
    showSplashTips: Boolean = false,
    onOpenWikiTip: ((String) -> Unit)? = null,
    onFinished: () -> Unit
) {
    val totalMs = StartupTiming.splashDurationMs(reducedMotion)
    var stage1 by remember { mutableStateOf(false) }
    var stage2 by remember { mutableStateOf(false) }
    var stage3 by remember { mutableStateOf(false) }
    var readyToEnter by remember { mutableStateOf(false) }
    var tipIndex by remember(visible) {
        mutableIntStateOf(
            if (UAO_SPLASH_TIPS.isNotEmpty()) kotlin.random.Random.nextInt(UAO_SPLASH_TIPS.size) else 0
        )
    }
    val progress = remember { Animatable(0f) }
    val emblemDraw = remember { Animatable(if (reducedMotion) 1f else 0f) }

    LaunchedEffect(visible, reducedMotion) {
        if (!visible) {
            readyToEnter = false
            stage1 = false
            stage2 = false
            stage3 = false
            return@LaunchedEffect
        }
        readyToEnter = false
        stage1 = true
        stage2 = false
        stage3 = false
        progress.snapTo(0f)
        emblemDraw.snapTo(if (reducedMotion) 1f else 0f)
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
                    animationSpec = tween(durationMillis = (totalMs * 0.68f).toInt().coerceAtLeast(600), easing = FastOutSlowInEasing)
                )
            }
        }
        delay(if (reducedMotion) 80L else 420L)
        stage2 = true
        delay(if (reducedMotion) 80L else 380L)
        stage3 = true
        drawJob.join()
        progressJob.join()
        // Intentionally stay visible until user taps to read MFTH Studio info
        readyToEnter = true
    }

    val logoScale by animateFloatAsState(
        targetValue = if (stage1 || reducedMotion) 1f else 0.92f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 720, easing = FastOutSlowInEasing),
        label = "splash_logo_scale"
    )
    val logoAlpha by animateFloatAsState(
        targetValue = if (stage1 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 640, easing = FastOutSlowInEasing),
        label = "splash_logo_alpha"
    )
    val mfthScale by animateFloatAsState(
        targetValue = if (stage2 || reducedMotion) 1f else 0.90f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 620, easing = FastOutSlowInEasing),
        label = "splash_mfth_scale"
    )
    val mfthAlpha by animateFloatAsState(
        targetValue = if (stage2 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 620, easing = FastOutSlowInEasing),
        label = "splash_mfth_alpha"
    )
    val founderAlpha by animateFloatAsState(
        targetValue = if (stage3 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 680, easing = FastOutSlowInEasing),
        label = "splash_founder_alpha"
    )
    val founderOffsetY by animateFloatAsState(
        targetValue = if (stage3 || reducedMotion) 0f else 14f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 680, easing = FastOutSlowInEasing),
        label = "splash_founder_offset"
    )
    val ruleWidthFraction by animateFloatAsState(
        targetValue = if (stage2 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 160 else 720, easing = FastOutSlowInEasing),
        label = "splash_rule_fraction"
    )
    val enterButtonAlpha by animateFloatAsState(
        targetValue = if (readyToEnter) 1f else 0.48f,
        animationSpec = tween(durationMillis = if (reducedMotion) 140 else 480, easing = FastOutSlowInEasing),
        label = "splash_enter_alpha"
    )
    val enterButtonScale by animateFloatAsState(
        targetValue = if (readyToEnter) 1f else 0.95f,
        animationSpec = tween(durationMillis = if (reducedMotion) 140 else 480, easing = FastOutSlowInEasing),
        label = "splash_enter_scale"
    )

    val mfthGlowPulse = if (reducedMotion) {
        0.85f
    } else {
        val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "splash_mfth_pulse")
        infinite.animateFloat(
            initialValue = 0.72f,
            targetValue = 1.0f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
            ),
            label = "splash_mfth_pulse_val"
        ).value
    }

    val bgColor = MaterialTheme.colorScheme.background
    val onBgColor = MaterialTheme.colorScheme.onBackground
    val primaryOrange = androidx.compose.ui.graphics.Color(0xFFFF7A00)
    val secondaryAmber = androidx.compose.ui.graphics.Color(0xFFFFB74D)
    val mfthGreen = androidx.compose.ui.graphics.Color(0xFF22C55E)
    val mfthGreenBright = androidx.compose.ui.graphics.Color(0xFF4ADE80)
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
            // Architectural aura: warm orange glow centered behind Pentagram, subtle green glow at bottom credits
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height * 0.36f)
                val radius = size.maxDimension * 0.48f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primaryOrange.copy(alpha = 0.14f * logoAlpha),
                            secondaryAmber.copy(alpha = 0.05f * mfthAlpha),
                            bgColor.copy(alpha = 0f)
                        ),
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center
                )
                val greenCenter = Offset(size.width / 2f, size.height * 0.90f)
                val greenRadius = size.maxDimension * 0.32f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            mfthGreen.copy(alpha = 0.10f * founderAlpha * mfthGlowPulse),
                            bgColor.copy(alpha = 0f)
                        ),
                        center = greenCenter,
                        radius = greenRadius
                    ),
                    radius = greenRadius,
                    center = greenCenter
                )
            }

            val tipBounceScale = if (reducedMotion) {
                1f
            } else {
                val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "minecraft_tip_bounce")
                infinite.animateFloat(
                    initialValue = 0.97f,
                    targetValue = 1.035f,
                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                        animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
                        repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                    ),
                    label = "minecraft_tip_bounce_val"
                ).value
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
            ) {
                Spacer(Modifier.weight(1f))

                // Minimalist clean center lockup: Pentagram + UAO System + Stylish Square Enter Button
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 8.dp)
                ) {
                    PentagramEmblem(
                        strokeColor = primaryOrange,
                        secondaryColor = secondaryAmber,
                        drawProgress = emblemDraw.value,
                        reducedMotion = reducedMotion,
                        modifier = Modifier
                            .size(120.dp)
                            .scale(logoScale)
                            .alpha(logoAlpha)
                    )

                    Spacer(Modifier.height(22.dp))

                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    fontWeight = FontWeight.Bold,
                                    color = onBgColor,
                                    letterSpacing = 8.sp
                                )
                            ) {
                                append("UAO ")
                            }
                            withStyle(
                                SpanStyle(
                                    fontWeight = FontWeight.Light,
                                    color = primaryOrange,
                                    letterSpacing = 6.sp
                                )
                            ) {
                                append("System")
                            }
                        },
                        fontSize = 25.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .scale(mfthScale)
                            .alpha(logoAlpha)
                            .testTag("splash_brand_uaosystem")
                    )

                    Spacer(Modifier.height(14.dp))

                    // Subtle animated orange hairline accent
                    Box(
                        modifier = Modifier
                            .width(92.dp)
                            .height(1.2.dp)
                            .background(outlineColor.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(ruleWidthFraction)
                                .height(1.2.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            primaryOrange.copy(alpha = 0.15f),
                                            secondaryAmber,
                                            primaryOrange.copy(alpha = 0.15f)
                                        )
                                    )
                                )
                        )
                    }

                    Spacer(Modifier.height(40.dp))

                    // Stylish architectural square-edged ENTRER button (lower-profile 60.dp height)
                    Surface(
                        onClick = onFinished,
                        shape = RoundedCornerShape(6.dp),
                        color = androidx.compose.ui.graphics.Color.Transparent,
                        border = BorderStroke(
                            width = if (readyToEnter) 1.4.dp else 1.dp,
                            brush = Brush.linearGradient(
                                colors = if (readyToEnter) {
                                    listOf(primaryOrange, secondaryAmber, primaryOrange)
                                } else {
                                    listOf(
                                        primaryOrange.copy(alpha = 0.45f),
                                        outlineColor.copy(alpha = 0.35f)
                                    )
                                }
                            )
                        ),
                        shadowElevation = if (readyToEnter) 10.dp else 0.dp,
                        modifier = Modifier
                            .width(120.dp)
                            .height(60.dp)
                            .scale(enterButtonScale)
                            .alpha(enterButtonAlpha)
                            .testTag("splash_enter_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            primaryOrange.copy(alpha = if (readyToEnter) 0.22f else 0.08f),
                                            bgColor.copy(alpha = 0.90f),
                                            primaryOrange.copy(alpha = if (readyToEnter) 0.10f else 0.03f)
                                        )
                                    )
                                )
                        ) {
                            // Crisp inner hairline frame for a luxury hardware console look
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(5.dp)
                                    .border(
                                        width = 0.7.dp,
                                        color = if (readyToEnter) primaryOrange.copy(alpha = 0.42f) else outlineColor.copy(alpha = 0.22f),
                                        shape = RoundedCornerShape(3.dp)
                                    )
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AnimatedPulseDot(
                                    color = if (readyToEnter) primaryOrange else secondaryAmber.copy(alpha = 0.65f),
                                    size = 6.dp
                                )
                                Text(
                                    text = "ENTRER",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 2.6.sp,
                                    color = onBgColor.copy(alpha = 0.96f),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.weight(if (showSplashTips && UAO_SPLASH_TIPS.isNotEmpty()) 0.48f else 1f))

                // Minecraft-inspired stylish studio splash tip (shown after first use, between ENTRER & bottom credits)
                if (showSplashTips && UAO_SPLASH_TIPS.isNotEmpty()) {
                    val activeTip = UAO_SPLASH_TIPS[tipIndex.mod(UAO_SPLASH_TIPS.size)]
                    val warmGold = androidx.compose.ui.graphics.Color(0xFFFFD54F)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(founderAlpha)
                            .offset(y = founderOffsetY.dp)
                            .testTag("splash_minecraft_tip_card")
                    ) {
                        AnimatedContent(
                            targetState = activeTip,
                            transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
                            label = "splash_tip_anim"
                        ) { tip ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "✦ ${tip.quote}",
                                    style = MaterialTheme.typography.titleSmall.copy(fontStyle = FontStyle.Italic),
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.5.sp,
                                    color = warmGold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .padding(horizontal = 12.dp)
                                        .graphicsLayer {
                                            rotationZ = if (reducedMotion) -1.2f else -2.2f
                                            scaleX = tipBounceScale
                                            scaleY = tipBounceScale
                                        }
                                        .testTag("splash_minecraft_quote")
                                )
                                Text(
                                    text = tip.subHint,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                onClick = {
                                    onOpenWikiTip?.invoke(activeTip.wikiQuery)
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = secondaryAmber.copy(alpha = 0.12f),
                                border = BorderStroke(0.85.dp, secondaryAmber.copy(alpha = 0.48f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("splash_tip_open_wiki")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                        contentDescription = null,
                                        tint = warmGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "En savoir plus · Wiki",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = onBgColor.copy(alpha = 0.94f)
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = null,
                                        tint = secondaryAmber,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    tipIndex = (tipIndex + 1) % UAO_SPLASH_TIPS.size
                                },
                                modifier = Modifier.testTag("splash_tip_next")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Astuce suivante",
                                    tint = secondaryAmber.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(0.52f))
                }

                // Quiet editorial footer: animated green MFTH Studio & Mahmoud Zuine credits + progress
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .padding(horizontal = 8.dp, vertical = 18.dp)
                        .alpha(founderAlpha)
                        .offset(y = founderOffsetY.dp)
                        .testTag("splash_credits_block")
                ) {
                    Text(
                        text = "Developed by MFTH Studio",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp,
                        color = mfthGreenBright.copy(alpha = 0.96f * mfthGlowPulse),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("splash_credit_developer")
                    )
                    Text(
                        text = "Founder: Mahmoud Zuine · Made in Morocco",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.6.sp,
                        color = onBgColor.copy(alpha = 0.88f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("splash_credit_founder")
                    )
                    Spacer(Modifier.height(0.dp).testTag("splash_credit_origin"))
                    Text(
                        text = "© 2010–2026 MFTH Studio. All rights reserved.",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        letterSpacing = 0.4.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("splash_credit_copyright")
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(outlineColor.copy(alpha = 0.24f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                                .height(2.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(primaryOrange, mfthGreenBright)
                                    )
                                )
                        )
                    }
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

                // Interactive quick-tour highlights inside onboarding guide
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth().testTag("onboarding_interactive_highlights")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "APERÇU RAPIDE DU STUDIO",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "• Analyze + Visualizer Studio : FFT-1024 temps réel & 18 plateformes mondiales en haut.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "• Bibliothèque directe : barre d'outils rétractable, multi-sélection & interconnexions.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "• Bouton LIVE carré & Workflow en bas : réactions IA & chaînes en 1 tap.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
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
