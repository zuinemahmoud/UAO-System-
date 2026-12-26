package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.models.AppWorkspaceMode
import com.example.data.prefs.AppExperienceTier

/**
 * Navigation destination model shared by bottom gesture bar and adaptive rail.
 */
data class UaoNavItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

enum class TopBarSwipeAction {
    NONE,
    SWITCH_TO_EXPERT,
    SWITCH_TO_SIMPLE,
    SWITCH_TO_LIBRARY,
    SWITCH_TO_STUDIO
}

/**
 * Pure Kotlin gesture math helpers (unit-testable without Compose instrumentation).
 */
object GestureNavigationHelper {

    fun nextTabIndex(
        currentIndex: Int,
        tabCount: Int,
        totalDragX: Float,
        thresholdPx: Float
    ): Int {
        if (tabCount <= 1 || thresholdPx <= 0f) return currentIndex.coerceAtLeast(0)
        return when {
            totalDragX <= -thresholdPx -> (currentIndex + 1).coerceAtMost(tabCount - 1)
            totalDragX >= thresholdPx -> (currentIndex - 1).coerceAtLeast(0)
            else -> currentIndex.coerceIn(0, tabCount - 1)
        }
    }

    fun resolveTopBarSwipe(
        experienceTier: AppExperienceTier,
        workspaceMode: AppWorkspaceMode,
        totalDragX: Float,
        thresholdPx: Float
    ): TopBarSwipeAction {
        if (thresholdPx <= 0f) return TopBarSwipeAction.NONE
        return when {
            totalDragX <= -thresholdPx -> when {
                experienceTier == AppExperienceTier.SIMPLE -> TopBarSwipeAction.SWITCH_TO_EXPERT
                workspaceMode == AppWorkspaceMode.LISTEN_LIBRARY -> TopBarSwipeAction.SWITCH_TO_STUDIO
                else -> TopBarSwipeAction.NONE
            }
            totalDragX >= thresholdPx -> when {
                experienceTier == AppExperienceTier.EXPERT && workspaceMode == AppWorkspaceMode.STUDIO_EDITING ->
                    TopBarSwipeAction.SWITCH_TO_LIBRARY
                experienceTier == AppExperienceTier.EXPERT && workspaceMode == AppWorkspaceMode.LISTEN_LIBRARY ->
                    TopBarSwipeAction.SWITCH_TO_SIMPLE
                else -> TopBarSwipeAction.NONE
            }
            else -> TopBarSwipeAction.NONE
        }
    }

    fun shouldOpenAssistantOnSwipeDown(totalDragY: Float, thresholdPx: Float): Boolean =
        thresholdPx > 0f && totalDragY >= thresholdPx
}

/**
 * Compact single-row interactive top gesture bar replacing the old double chip header.
 * Supports tap pills and horizontal swipe (Simple <-> Expert <-> Library <-> Studio)
 * plus swipe-down to launch the Workflow Assistant.
 */
@Composable
fun InteractiveTopGestureBar(
    experienceTier: AppExperienceTier,
    workspaceMode: AppWorkspaceMode,
    onSelectSimple: () -> Unit,
    onSelectExpert: () -> Unit,
    onSelectLibrary: () -> Unit,
    onSelectStudio: () -> Unit,
    onSwipeDownAssistant: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 48.dp.toPx() }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(experienceTier, workspaceMode) {
                var dragX = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragX = 0f },
                    onDragEnd = {
                        when (GestureNavigationHelper.resolveTopBarSwipe(experienceTier, workspaceMode, dragX, swipeThresholdPx)) {
                            TopBarSwipeAction.SWITCH_TO_EXPERT -> {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectExpert()
                            }
                            TopBarSwipeAction.SWITCH_TO_SIMPLE -> {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectSimple()
                            }
                            TopBarSwipeAction.SWITCH_TO_LIBRARY -> {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectLibrary()
                            }
                            TopBarSwipeAction.SWITCH_TO_STUDIO -> {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectStudio()
                            }
                            TopBarSwipeAction.NONE -> Unit
                        }
                    }
                ) { _, dragAmount -> dragX += dragAmount }
            }
            .pointerInput(Unit) {
                var dragY = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragY = 0f },
                    onDragEnd = {
                        if (GestureNavigationHelper.shouldOpenAssistantOnSwipeDown(dragY, swipeThresholdPx)) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSwipeDownAssistant()
                        }
                    }
                ) { _, dragAmount -> dragY += dragAmount }
            }
            .testTag("top_gesture_bar")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GestureTierPill(
                    selected = experienceTier == AppExperienceTier.SIMPLE,
                    label = "Simple · IA",
                    icon = Icons.Default.AutoAwesome,
                    onClick = onSelectSimple,
                    modifier = Modifier.testTag("experience_tier_simple")
                )
                GestureTierPill(
                    selected = experienceTier == AppExperienceTier.EXPERT,
                    label = "Expert",
                    icon = Icons.Default.Tune,
                    onClick = onSelectExpert,
                    modifier = Modifier.testTag("experience_tier_expert")
                )

                AnimatedVisibility(
                    visible = experienceTier == AppExperienceTier.EXPERT,
                    enter = fadeIn() + slideInHorizontally(),
                    exit = fadeOut() + slideOutHorizontally()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VerticalDivider(
                            modifier = Modifier
                                .height(22.dp)
                                .padding(horizontal = 2.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        GestureTierPill(
                            selected = workspaceMode == AppWorkspaceMode.LISTEN_LIBRARY,
                            label = stringResource(R.string.mode_listen_library),
                            icon = Icons.Default.LibraryMusic,
                            onClick = onSelectLibrary,
                            modifier = Modifier.testTag("workspace_mode_a")
                        )
                        GestureTierPill(
                            selected = workspaceMode == AppWorkspaceMode.STUDIO_EDITING,
                            label = stringResource(R.string.mode_studio_editing),
                            icon = null,
                            onClick = onSelectStudio,
                            modifier = Modifier.testTag("workspace_mode_b")
                        )
                    }
                }
            }
            // Subtle centered gesture affordance indicator (swipe down for Assistant)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                )
            }
        }
    }
}

@Composable
private fun GestureTierPill(
    selected: Boolean,
    label: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = if (icon != null) {
            { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) }
        } else null,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        modifier = modifier.heightIn(min = 48.dp)
    )
}

/**
 * Interactive bottom navigation bar for Compact (< 600 dp) screens.
 * Supports horizontal swipe between adjacent tabs and enforces WindowInsets.navigationBars.
 */
@Composable
fun InteractiveBottomGestureBar(
    items: List<UaoNavItem>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 56.dp.toPx() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(selectedIndex, items.size) {
                var dragX = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragX = 0f },
                    onDragEnd = {
                        val target = GestureNavigationHelper.nextTabIndex(
                            currentIndex = selectedIndex,
                            tabCount = items.size,
                            totalDragX = dragX,
                            thresholdPx = swipeThresholdPx
                        )
                        if (target != selectedIndex) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectIndex(target)
                        }
                    }
                ) { _, dragAmount -> dragX += dragAmount }
            }
            .testTag("bottom_gesture_bar")
    ) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            windowInsets = WindowInsets.navigationBars
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectIndex(index) },
                    icon = { Icon(item.icon, contentDescription = item.label) },
                    label = {
                        Text(
                            text = item.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag(item.testTag)
                )
            }
        }
    }
}

/**
 * Adaptive NavigationRail for Medium/Expanded (>= 600 dp) screens with an
 * Assistant quick-launch header button and matching test tags.
 */
@Composable
fun AdaptiveGestureNavigationRail(
    items: List<UaoNavItem>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    onOpenAssistant: () -> Unit,
    modifier: Modifier = Modifier
) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface,
        header = {
            FilledTonalIconButton(
                onClick = onOpenAssistant,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .testTag("rail_assistant_button")
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = "Ouvrir l'Assistant Audio Workflow"
                )
            }
        },
        modifier = modifier.testTag("adaptive_navigation_rail")
    ) {
        items.forEachIndexed { index, item ->
            val selected = index == selectedIndex
            NavigationRailItem(
                selected = selected,
                onClick = { onSelectIndex(index) },
                icon = { Icon(item.icon, contentDescription = item.label) },
                label = {
                    Text(
                        text = item.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier.testTag(item.testTag)
            )
        }
    }
}
