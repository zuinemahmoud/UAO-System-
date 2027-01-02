package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription as semanticsContentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.core.models.ModuleType
import com.example.ui.theme.UaoThemeId
import com.example.ui.theme.colorSchemeForTheme

val LocalAnimatedIconsEnabled = compositionLocalOf { true }
val LocalVariedIconColors = compositionLocalOf { true }
val LocalActiveThemeId = compositionLocalOf { UaoThemeId.DARK_STUDIO }

@Immutable
data class ModuleIconColors(
    val container: Color,
    val content: Color,
    val border: Color
)

/**
 * Provides distinct semantic icon colors per module for colorful themes,
 * while preserving tasteful high-contrast neutral shades on monochrome themes.
 */
fun moduleAccentColors(
    module: ModuleType,
    themeId: UaoThemeId,
    variedColors: Boolean = true
): ModuleIconColors {
    val cs = colorSchemeForTheme(themeId)
    if (!variedColors) {
        return ModuleIconColors(
            container = cs.primaryContainer,
            content = cs.onPrimaryContainer,
            border = cs.primary.copy(alpha = 0.35f)
        )
    }

    if (themeId.isMonochrome) {
        val toneIndex = when (module) {
            ModuleType.ANALYZE, ModuleType.MASTER, ModuleType.AI_CREATIVE, ModuleType.LIVE_CONSOLE -> 0
            ModuleType.CLEANING, ModuleType.ENHANCE, ModuleType.VOCAL_STUDIO, ModuleType.MODEL_MANAGER -> 1
            ModuleType.EXPORT, ModuleType.BATCH, ModuleType.COMPARE, ModuleType.FX_RACK -> 2
            else -> 3
        }
        return if (themeId.isDark) {
            val container = when (toneIndex) {
                0 -> cs.onSurface.copy(alpha = 0.18f)
                1 -> cs.onSurface.copy(alpha = 0.13f)
                2 -> cs.onSurface.copy(alpha = 0.09f)
                else -> cs.surfaceContainerHigh
            }
            val content = when (toneIndex) {
                0 -> cs.primary
                1 -> cs.tertiary
                2 -> cs.secondary
                else -> cs.onSurface
            }
            ModuleIconColors(container, content, content.copy(alpha = 0.32f))
        } else {
            val container = when (toneIndex) {
                0 -> cs.primary.copy(alpha = 0.14f)
                1 -> cs.primary.copy(alpha = 0.10f)
                2 -> cs.secondary.copy(alpha = 0.12f)
                else -> cs.surfaceContainerHigh
            }
            val content = when (toneIndex) {
                0 -> cs.primary
                1 -> cs.tertiary
                2 -> cs.secondary
                else -> cs.onSurface
            }
            ModuleIconColors(container, content, content.copy(alpha = 0.28f))
        }
    }

    // Distinct studio hues per functional group (dark vs light WCAG-safe contrast pairs)
    val accentHex: Long = when (module) {
        ModuleType.ANALYZE -> 0xFF0EA5E9 // sky cyan
        ModuleType.CLEANING -> 0xFF10B981 // emerald
        ModuleType.MASTER -> 0xFFF59E0B // amber gold
        ModuleType.ENHANCE -> 0xFF8B5CF6 // violet
        ModuleType.COMPARE -> 0xFF3B82F6 // cobalt
        ModuleType.METADATA -> 0xFFEC4899 // magenta pink
        ModuleType.FINGERPRINT -> 0xFF14B8A6 // teal
        ModuleType.WATERMARK -> 0xFF22C55E // green shield
        ModuleType.EXPORT -> 0xFF6366F1 // indigo
        ModuleType.BATCH -> 0xFFF97316 // orange
        ModuleType.PRESETS -> 0xFFA855F7 // purple
        ModuleType.REPORTS -> 0xFF64748B // slate blue
        ModuleType.AUDIO_EDITOR -> 0xFFEF4444 // coral red
        ModuleType.VOCAL_STUDIO -> 0xFFF43F5E // rose
        ModuleType.SAMPLE_STUDIO -> 0xFF06B6D4 // bright cyan
        ModuleType.FX_RACK -> 0xFFD946EF // fuchsia
        ModuleType.AI_CREATIVE -> 0xFFEAB308 // luminous yellow-gold
        ModuleType.MODEL_MANAGER -> 0xFF2DD4BF // aqua mint
        ModuleType.SOUNDCLOUD -> 0xFFFB923C // warm orange
        ModuleType.HELP_ABOUT -> 0xFF60A5FA // soft blue
        ModuleType.MIDI_STUDIO -> 0xFF34D399 // jade
        ModuleType.PROJECT_MANAGER -> 0xFF818CF8 // periwinkle
        ModuleType.LIVE_CONSOLE -> 0xFFFB7185 // coral rose
        ModuleType.VISUALIZER_STUDIO -> 0xFF38BDF8 // electric sky
        ModuleType.COVER_STUDIO -> 0xFFC084FC // lavender
        ModuleType.QUICK_ACTIONS -> 0xFF84CC16 // lime volt
    }

    val lightAccentHex: Long = when (module) {
        ModuleType.ANALYZE -> 0xFF0369A1
        ModuleType.CLEANING -> 0xFF047857
        ModuleType.MASTER -> 0xFFB45309
        ModuleType.ENHANCE -> 0xFF6D28D9
        ModuleType.COMPARE -> 0xFF1D4ED8
        ModuleType.METADATA -> 0xFFBE185D
        ModuleType.FINGERPRINT -> 0xFF0F766E
        ModuleType.WATERMARK -> 0xFF15803D
        ModuleType.EXPORT -> 0xFF4338CA
        ModuleType.BATCH -> 0xFFC2410C
        ModuleType.PRESETS -> 0xFF7E22CE
        ModuleType.REPORTS -> 0xFF475569
        ModuleType.AUDIO_EDITOR -> 0xFFB91C1C
        ModuleType.VOCAL_STUDIO -> 0xFFBE123C
        ModuleType.SAMPLE_STUDIO -> 0xFF0E7490
        ModuleType.FX_RACK -> 0xFFA21CAF
        ModuleType.AI_CREATIVE -> 0xFFA16207
        ModuleType.MODEL_MANAGER -> 0xFF0F766E
        ModuleType.SOUNDCLOUD -> 0xFFC2410C
        ModuleType.HELP_ABOUT -> 0xFF2563EB
        ModuleType.MIDI_STUDIO -> 0xFF047857
        ModuleType.PROJECT_MANAGER -> 0xFF4F46E5
        ModuleType.LIVE_CONSOLE -> 0xFFBE123C
        ModuleType.VISUALIZER_STUDIO -> 0xFF0284C7
        ModuleType.COVER_STUDIO -> 0xFF7C3AED
        ModuleType.QUICK_ACTIONS -> 0xFF4D7C0F
    }

    val content = Color(if (themeId.isDark) accentHex else lightAccentHex)
    return ModuleIconColors(
        container = content.copy(alpha = if (themeId.isDark) 0.18f else 0.13f),
        content = content,
        border = content.copy(alpha = if (themeId.isDark) 0.40f else 0.30f)
    )
}

@Composable
fun animationsAllowed(): Boolean {
    val reduceMotion = rememberReduceMotion()
    val prefEnabled = LocalAnimatedIconsEnabled.current
    return prefEnabled && !reduceMotion
}

/**
 * Gentle breathing + slow shimmer tilt for AI sparkle entry points.
 * Falls back to a crisp static icon when animations are disabled or OS reduce-motion is on.
 */
@Composable
fun AnimatedAiSparkleIcon(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 20.dp,
    active: Boolean = true,
    contentDescription: String? = null
) {
    val animate = active && animationsAllowed()
    if (!animate) {
        Icon(
            imageVector = Icons.Default.AutoAwesome,
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier.size(size)
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "ai_sparkle")
    val scale by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ai_sparkle_scale"
    )
    val rotation by transition.animateFloat(
        initialValue = -8f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ai_sparkle_rot"
    )
    Icon(
        imageVector = Icons.Default.AutoAwesome,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                rotationZ = rotation
            }
    )
}

/**
 * Subtle rotating icon for running processing states (sync / mastering / analysis).
 */
@Composable
fun AnimatedProcessingIcon(
    modifier: Modifier = Modifier,
    imageVector: ImageVector = Icons.Default.Sync,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 18.dp,
    running: Boolean = true,
    contentDescription: String? = null
) {
    val animate = running && animationsAllowed()
    val angle = if (animate) {
        val transition = rememberInfiniteTransition(label = "proc_spin")
        val a by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "proc_angle"
        )
        a
    } else 0f
    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .rotate(angle)
    )
}

/**
 * Compact 3-bar audio equalizer that gently dances while audio is playing.
 */
@Composable
fun AnimatedAudioBarsIcon(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    barHeight: Dp = 14.dp
) {
    val animate = isPlaying && animationsAllowed()
    val h1: Float
    val h2: Float
    val h3: Float
    if (animate) {
        val transition = rememberInfiniteTransition(label = "audio_bars")
        val a by transition.animateFloat(
            initialValue = 0.28f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar1"
        )
        val b by transition.animateFloat(
            initialValue = 0.95f,
            targetValue = 0.30f,
            animationSpec = infiniteRepeatable(tween(360, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar2"
        )
        val c by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.88f,
            animationSpec = infiniteRepeatable(tween(510, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar3"
        )
        h1 = a; h2 = b; h3 = c
    } else if (isPlaying) {
        h1 = 0.55f; h2 = 0.95f; h3 = 0.40f
    } else {
        h1 = 0.30f; h2 = 0.30f; h3 = 0.30f
    }

    Row(
        modifier = modifier.height(barHeight),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        listOf(h1, h2, h3).forEach { frac ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(barHeight * frac)
                    .clip(RoundedCornerShape(2.dp))
                    .background(tint)
            )
        }
    }
}

/**
 * Live subtle pulsing status dot for active jobs, live AI status, or playing indicators.
 */
@Composable
fun AnimatedPulseDot(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp,
    active: Boolean = true
) {
    val animate = active && animationsAllowed()
    val scale: Float
    val alpha: Float
    if (animate) {
        val transition = rememberInfiniteTransition(label = "pulse_dot")
        val p by transition.animateFloat(
            initialValue = 0.78f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pulse_scale"
        )
        val al by transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pulse_alpha"
        )
        scale = p
        alpha = al
    } else {
        scale = 1f
        alpha = 1f
    }
    Box(
        modifier = modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(color.copy(alpha = alpha))
    )
}

/**
 * Subtle energetic micro-pulse bolt icon for Quick Access / Quick Actions launchers.
 */
@Composable
fun AnimatedBoltIcon(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 18.dp,
    active: Boolean = true,
    contentDescription: String? = null
) {
    val animate = active && animationsAllowed()
    val scale = if (animate) {
        val transition = rememberInfiniteTransition(label = "bolt_pulse")
        val s by transition.animateFloat(
            initialValue = 0.94f,
            targetValue = 1.09f,
            animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bolt_scale"
        )
        s
    } else 1f
    Icon(
        imageVector = Icons.Default.Bolt,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .scale(scale)
    )
}

/**
 * Distinct animated signal-cone icon representing the global "Voir calculs & Envoyer le travail"
 * action hub. Pulses gently when pending work or active jobs are present.
 */
@Composable
fun AnimatedSendJobIcon(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    stripeColor: Color = MaterialTheme.colorScheme.onPrimary,
    size: Dp = 20.dp,
    active: Boolean = true,
    contentDescription: String? = null
) {
    val animate = active && animationsAllowed()
    val scale = if (animate) {
        val transition = rememberInfiniteTransition(label = "send_job_cone")
        val s by transition.animateFloat(
            initialValue = 0.93f,
            targetValue = 1.09f,
            animationSpec = infiniteRepeatable(tween(950, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "cone_scale"
        )
        s
    } else 1f

    val semanticModifier = if (contentDescription != null) {
        modifier.semantics { this.semanticsContentDescription = contentDescription }
    } else modifier

    Canvas(
        modifier = semanticModifier
            .size(size)
            .scale(scale)
    ) {
        val w = this.size.width
        val h = this.size.height
        val conePath = Path().apply {
            moveTo(w * 0.50f, h * 0.10f)
            lineTo(w * 0.80f, h * 0.80f)
            lineTo(w * 0.20f, h * 0.80f)
            close()
        }
        drawPath(path = conePath, color = tint)
        drawLine(
            color = stripeColor.copy(alpha = 0.92f),
            start = Offset(w * 0.36f, h * 0.44f),
            end = Offset(w * 0.64f, h * 0.44f),
            strokeWidth = h * 0.09f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = stripeColor.copy(alpha = 0.78f),
            start = Offset(w * 0.29f, h * 0.63f),
            end = Offset(w * 0.71f, h * 0.63f),
            strokeWidth = h * 0.08f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.12f, h * 0.86f),
            end = Offset(w * 0.88f, h * 0.86f),
            strokeWidth = h * 0.11f,
            cap = StrokeCap.Round
        )
        drawPath(
            path = conePath,
            color = tint.copy(alpha = 0.35f),
            style = Stroke(width = w * 0.04f)
        )
    }
}

/**
 * Animated cleaning sweep icon for Cleaning module headers and quick actions.
 */
@Composable
fun AnimatedCleaningIcon(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 20.dp,
    active: Boolean = true,
    contentDescription: String? = null
) {
    val animate = active && animationsAllowed()
    val tilt = if (animate) {
        val transition = rememberInfiniteTransition(label = "cleaning_sweep")
        val deg by transition.animateFloat(
            initialValue = -10f,
            targetValue = 10f,
            animationSpec = infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "cleaning_tilt"
        )
        deg
    } else 0f
    Icon(
        imageVector = Icons.Default.CleaningServices,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .rotate(tilt)
    )
}

/**
 * Animated diagnostic pulse icon for Studio Diagnostics cards and buttons.
 */
@Composable
fun AnimatedDiagnosticIcon(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 20.dp,
    active: Boolean = true,
    contentDescription: String? = null
) {
    val animate = active && animationsAllowed()
    val scale = if (animate) {
        val transition = rememberInfiniteTransition(label = "diag_pulse")
        val s by transition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.10f,
            animationSpec = infiniteRepeatable(tween(1150, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "diag_scale"
        )
        s
    } else 1f
    Icon(
        imageVector = Icons.Default.MonitorHeart,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .scale(scale)
    )
}

/**
 * Animated microphone pulse icon for voice assistant triggers (stronger wave when listening).
 */
@Composable
fun AnimatedMicWaveIcon(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 20.dp,
    listening: Boolean = false,
    contentDescription: String? = null
) {
    val animate = animationsAllowed()
    val scale = if (animate) {
        val transition = rememberInfiniteTransition(label = "mic_wave")
        val s by transition.animateFloat(
            initialValue = if (listening) 0.88f else 0.96f,
            targetValue = if (listening) 1.18f else 1.05f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (listening) 580 else 1800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "mic_scale"
        )
        s
    } else 1f
    Icon(
        imageVector = Icons.Default.Mic,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .scale(scale)
    )
}

/**
 * Subtle rotating settings / expert gear icon for studio top bars and settings shortcuts.
 */
@Composable
fun AnimatedStudioGearIcon(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 20.dp,
    active: Boolean = true,
    contentDescription: String? = null
) {
    val animate = active && animationsAllowed()
    val angle = if (animate) {
        val transition = rememberInfiniteTransition(label = "studio_gear")
        val a by transition.animateFloat(
            initialValue = -12f,
            targetValue = 12f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "studio_gear_angle"
        )
        a
    } else 0f
    Icon(
        imageVector = Icons.Default.Settings,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .rotate(angle)
    )
}

/**
 * Subtle animated output file beacon for Output / Renders shortcuts.
 */
@Composable
fun AnimatedOutputBeaconIcon(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 20.dp,
    active: Boolean = false,
    contentDescription: String? = null
) {
    val animate = active && animationsAllowed()
    val scale = if (animate) {
        val transition = rememberInfiniteTransition(label = "output_beacon")
        val s by transition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "output_beacon_scale"
        )
        s
    } else 1f
    Icon(
        imageVector = Icons.Default.AudioFile,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .scale(scale)
    )
}


