package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.material.icons.filled.GraphicEq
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
fun MfthSplashOverlay(
    visible: Boolean,
    reducedMotion: Boolean,
    onFinished: () -> Unit
) {
    val totalMs = StartupTiming.splashDurationMs(reducedMotion)
    var stage1 by remember { mutableStateOf(false) }
    var stage2 by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(visible, reducedMotion) {
        if (!visible) return@LaunchedEffect
        progress.snapTo(0f)
        stage1 = true
        val progressJob = launch {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = totalMs.toInt(), easing = LinearEasing)
            )
        }
        delay(if (reducedMotion) 120L else 420L)
        stage2 = true
        delay((totalMs - if (reducedMotion) 120L else 420L).coerceAtLeast(200L))
        progressJob.join()
        onFinished()
    }

    val logoScale by animateFloatAsState(
        targetValue = if (stage1 || reducedMotion) 1f else 0.88f,
        animationSpec = tween(durationMillis = if (reducedMotion) 180 else 650, easing = FastOutSlowInEasing),
        label = "splash_logo_scale"
    )
    val logoAlpha by animateFloatAsState(
        targetValue = if (stage1 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 180 else 580, easing = FastOutSlowInEasing),
        label = "splash_logo_alpha"
    )
    val subtitleAlpha by animateFloatAsState(
        targetValue = if (stage2 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 180 else 560, easing = FastOutSlowInEasing),
        label = "splash_subtitle_alpha"
    )
    val ruleWidthFraction by animateFloatAsState(
        targetValue = if (stage2 || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 180 else 620, easing = FastOutSlowInEasing),
        label = "splash_rule_fraction"
    )

    val bgColor = MaterialTheme.colorScheme.background
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(160)),
        exit = fadeOut(animationSpec = tween(360))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgColor)
                .clickable(onClick = onFinished)
                .testTag("mfth_splash_overlay")
        ) {
            // Subtle editorial radial glow & minimal concentric studio rings
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height * 0.46f)
                val baseRadius = size.minDimension * 0.44f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = 0.11f * logoAlpha),
                            secondaryColor.copy(alpha = 0.04f * subtitleAlpha),
                            bgColor.copy(alpha = 0f)
                        ),
                        center = center,
                        radius = baseRadius * 1.15f
                    ),
                    radius = baseRadius * 1.15f,
                    center = center
                )
                drawCircle(
                    color = outlineColor.copy(alpha = 0.28f * logoAlpha),
                    radius = baseRadius * 0.62f * logoScale,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
                drawCircle(
                    color = primaryColor.copy(alpha = 0.16f * subtitleAlpha),
                    radius = baseRadius * 0.82f,
                    center = center,
                    style = Stroke(width = 0.75.dp.toPx())
                )
            }

            // Center minimalist brand lockup: UAOSystem + hairline + MFTH Studio
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 36.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.45f)),
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .size(72.dp)
                        .scale(logoScale)
                        .alpha(logoAlpha)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "UAOSystem",
                            tint = primaryColor,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onBackground)) {
                            append("UAO")
                        }
                        withStyle(SpanStyle(fontWeight = FontWeight.Light, color = primaryColor)) {
                            append("System")
                        }
                    },
                    fontSize = 34.sp,
                    letterSpacing = 5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .scale(logoScale)
                        .alpha(logoAlpha)
                        .testTag("splash_brand_uaosystem")
                )

                Box(
                    modifier = Modifier
                        .width(148.dp)
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(ruleWidthFraction)
                            .height(1.dp)
                            .background(primaryColor.copy(alpha = 0.72f))
                    )
                }

                Text(
                    text = "MFTH Studio",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 4.sp,
                    color = secondaryColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .alpha(subtitleAlpha)
                        .testTag("splash_brand_mfth")
                )
            }

            // Quiet footer: brand credits & hairline delay indicator
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 32.dp)
                    .alpha(subtitleAlpha)
                    .testTag("splash_credits_block")
            ) {
                Text(
                    text = "MUSIC FROM THE HEART",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 2.6.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Developed by MFTH Studio",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.9f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("splash_credit_developer")
                )
                Text(
                    text = "Founder: Mahmoud Zuine",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("splash_credit_founder")
                )
                Text(
                    text = "Made in Morocco",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.Medium,
                    color = secondaryColor.copy(alpha = 0.92f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("splash_credit_origin")
                )
                Text(
                    text = "© 2010–2026 MFTH Studio. All rights reserved.",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("splash_credit_copyright")
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(124.dp)
                        .height(2.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(primaryColor)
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
