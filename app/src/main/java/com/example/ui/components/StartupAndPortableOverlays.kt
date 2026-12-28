package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.prefs.AppExperienceTier
import com.example.data.prefs.UaoPreferences
import kotlinx.coroutines.delay

@Composable
fun MfthSplashOverlay(
    visible: Boolean,
    reducedMotion: Boolean,
    onFinished: () -> Unit
) {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(visible, reducedMotion) {
        if (!visible) return@LaunchedEffect
        started = true
        delay(if (reducedMotion) 250L else 1150L)
        onFinished()
    }

    val scale by animateFloatAsState(
        targetValue = if (started || reducedMotion) 1f else 0.90f,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 480),
        label = "splash_scale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (started || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 420),
        label = "splash_alpha"
    )

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(120)),
        exit = fadeOut(animationSpec = tween(260))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .clickable(onClick = onFinished)
                .testTag("mfth_splash_overlay"),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .padding(32.dp)
                    .scale(scale)
                    .alpha(alpha)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(84.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "UAO System",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }
                Text(
                    text = "UAO SYSTEM",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "MFTH STUDIO · MUSIC FROM THE HEART",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Appuyez pour continuer",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun FirstLaunchOnboardingDialog(
    initialPrefs: UaoPreferences,
    onComplete: (userName: String, studio: String, tier: AppExperienceTier, ecoPower: Boolean) -> Unit,
    onSkipWithDefaults: () -> Unit
) {
    var userName by remember(initialPrefs.setupUserName) { mutableStateOf(initialPrefs.setupUserName) }
    var studio by remember(initialPrefs.setupStudio) { mutableStateOf(initialPrefs.setupStudio) }
    var selectedTier by remember(initialPrefs.appExperienceTier) {
        mutableStateOf(AppExperienceTier.fromId(initialPrefs.appExperienceTier))
    }
    var ecoPower by remember(initialPrefs.ecoPowerMode) { mutableStateOf(initialPrefs.ecoPowerMode) }

    AlertDialog(
        onDismissRequest = onSkipWithDefaults,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Bienvenue dans UAO System",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Configuration rapide (30 s · modifiable à tout moment)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "1. Identité Studio (optionnel, pour crédits & pochettes)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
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

                HorizontalDivider()

                Text(
                    text = "2. Interface principale",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedTier == AppExperienceTier.SIMPLE,
                        onClick = { selectedTier = AppExperienceTier.SIMPLE },
                        leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Simple (IA)", maxLines = 1) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_tier_simple")
                    )
                    FilterChip(
                        selected = selectedTier == AppExperienceTier.EXPERT,
                        onClick = { selectedTier = AppExperienceTier.EXPERT },
                        leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Expert", maxLines = 1) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_tier_expert")
                    )
                }

                HorizontalDivider()

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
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
                                    text = "Mode Éco Énergie & Basse RAM",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Réduit animations, splash et charge mémoire.",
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

                Text(
                    text = "Confidentialité : audio 100 % local, zéro cloud imposé, clés stockées uniquement dans Keystore AES-256.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onComplete(userName, studio, selectedTier, ecoPower) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_confirm_button")
            ) {
                Text("Démarrer l'Atelier")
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
