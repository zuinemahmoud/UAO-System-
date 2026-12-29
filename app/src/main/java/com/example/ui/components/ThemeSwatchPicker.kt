package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.UaoThemeId
import com.example.ui.theme.colorSchemeForTheme

private enum class ThemeFilter(val label: String) {
    ALL("Tous"),
    HIGH_CONTRAST("Contraste+"),
    DARK("Sombres"),
    LIGHT("Clairs"),
    MONO("Monochrome")
}

/**
 * Reusable visual swatch selector for all 19 UAO themes (including 6 monochrome palettes).
 * Features quick filter chips and enforces >= 48.dp touch targets with clear contrast preview dots.
 */
@Composable
fun ThemeSwatchPicker(
    selectedTheme: UaoThemeId,
    onSelectTheme: (UaoThemeId) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val activeCs = colorSchemeForTheme(selectedTheme)
    var activeFilter by remember { mutableStateOf(ThemeFilter.ALL) }
    val filteredThemes = remember(activeFilter) {
        when (activeFilter) {
            ThemeFilter.ALL -> UaoThemeId.entries
            ThemeFilter.HIGH_CONTRAST -> UaoThemeId.entries.filter { it.isHighContrast }
            ThemeFilter.DARK -> UaoThemeId.entries.filter { it.isDark }
            ThemeFilter.LIGHT -> UaoThemeId.entries.filter { !it.isDark }
            ThemeFilter.MONO -> UaoThemeId.entries.filter { it.isMonochrome }
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!compact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = when {
                            selectedTheme.isMonochrome -> Icons.Default.Contrast
                            selectedTheme.isDark -> Icons.Default.DarkMode
                            else -> Icons.Default.LightMode
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        "${selectedTheme.label} · ${UaoThemeId.entries.size} thèmes",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = activeCs.primaryContainer
                ) {
                    Text(
                        when {
                            selectedTheme.isHighContrast -> "Contraste+"
                            selectedTheme.isMonochrome && selectedTheme.isDark -> "Mono sombre"
                            selectedTheme.isMonochrome -> "Mono clair"
                            selectedTheme.isDark -> "Sombre"
                            else -> "Clair"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = activeCs.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // Quick filter row (Tous / Contraste+ / Sombres / Clairs / Monochrome)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ThemeFilter.entries, key = { it.name }) { filter ->
                val count = remember(filter) {
                    when (filter) {
                        ThemeFilter.ALL -> UaoThemeId.entries.size
                        ThemeFilter.HIGH_CONTRAST -> UaoThemeId.entries.count { it.isHighContrast }
                        ThemeFilter.DARK -> UaoThemeId.entries.count { it.isDark }
                        ThemeFilter.LIGHT -> UaoThemeId.entries.count { !it.isDark }
                        ThemeFilter.MONO -> UaoThemeId.entries.count { it.isMonochrome }
                    }
                }
                FilterChip(
                    selected = activeFilter == filter,
                    onClick = { activeFilter = filter },
                    leadingIcon = if (filter == ThemeFilter.MONO) {
                        {
                            Icon(
                                Icons.Default.Contrast,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    } else null,
                    label = {
                        Text(
                            "${filter.label} ($count)",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("theme_filter_${filter.name.lowercase()}")
                )
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp)
        ) {
            items(filteredThemes, key = { it.name }) { tid ->
                val cs = colorSchemeForTheme(tid)
                val isSelected = selectedTheme == tid
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = cs.surface,
                    modifier = Modifier
                        .width(if (compact) 124.dp else 154.dp)
                        .heightIn(min = if (compact) 60.dp else 80.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) cs.primary else cs.outline.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable { onSelectTheme(tid) }
                        .testTag("theme_swatch_${tid.name.lowercase()}")
                ) {
                    Column(
                        modifier = Modifier
                            .background(cs.background.copy(alpha = 0.55f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(cs.primary)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(cs.secondary)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(cs.tertiary)
                                )
                                if (tid.isMonochrome) {
                                    Text(
                                        "MONO",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            if (isSelected) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = "Thème actif",
                                    tint = cs.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        Text(
                            text = tid.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!compact && tid.subtitle.isNotBlank()) {
                            Text(
                                text = tid.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
