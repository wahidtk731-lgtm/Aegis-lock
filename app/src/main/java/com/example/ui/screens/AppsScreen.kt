package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.InstalledAppInfo
import com.example.system.InstalledAppsScanner
import com.example.ui.AppFilter
import com.example.ui.VaultUiState
import com.example.ui.components.AppIconView
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassFilterPill
import com.example.ui.components.SystemAppBadge
import com.example.ui.theme.LocalLiquidGlass

@Composable
fun AppsScreen(
    uiState: VaultUiState,
    scanner: InstalledAppsScanner,
    onSearchQueryChange: (String) -> Unit,
    onSelectFilter: (AppFilter) -> Unit,
    onToggleAppLock: (InstalledAppInfo, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val glass = LocalLiquidGlass.current

    val filteredApps = remember(
        uiState.installedApps,
        uiState.searchQuery,
        uiState.selectedFilter,
        uiState.effectiveLockedPackages
    ) {
        val q = uiState.searchQuery.trim().lowercase()
        uiState.installedApps.filter { app ->
            val matchesFilter = when (uiState.selectedFilter) {
                AppFilter.ALL -> true
                AppFilter.SYSTEM -> app.isSystemApp
                AppFilter.USER -> !app.isSystemApp
                AppFilter.LOCKED -> app.packageName in uiState.effectiveLockedPackages
            }
            val matchesQuery = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
        ) {
            // Clean Liquid Glass Header with Settings button
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (uiState.isProtectionActive) glass.statusActive
                                        else glass.statusWarning
                                    )
                            )
                            Text(
                                text = if (uiState.isProtectionActive) {
                                    "${uiState.totalLockedCount} locked · Protection On"
                                } else {
                                    "${uiState.totalLockedCount} locked · Setup Needed"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    LiquidGlassCard(
                        shape = CircleShape,
                        elevated = true,
                        modifier = Modifier
                            .size(48.dp)
                            .clickable(onClick = onOpenSettings)
                            .testTag("open_settings_button")
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = stringResource(R.string.settings_title),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                // Compact 1-tap permission banner (only shown if missing Usage Access or Overlay)
                if (!uiState.permissions.allCoreGranted) {
                    LiquidGlassCard(
                        shape = RoundedCornerShape(18.dp),
                        accentBorder = glass.statusWarning,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = glass.statusWarning,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.perm_banner_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!uiState.permissions.hasUsageStats) {
                                    LiquidGlassFilterPill(
                                        label = stringResource(R.string.perm_usage_short),
                                        selected = true,
                                        onClick = onOpenUsageAccess,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("perm_usage_button")
                                    )
                                }
                                if (!uiState.permissions.hasOverlay) {
                                    LiquidGlassFilterPill(
                                        label = stringResource(R.string.perm_overlay_short),
                                        selected = true,
                                        onClick = onOpenOverlaySettings,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("perm_overlay_button")
                                    )
                                }
                            }
                        }
                    }
                }

                // Liquid Glass Search Bar
                LiquidGlassCard(
                    shape = RoundedCornerShape(50),
                    elevated = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (uiState.searchQuery.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.apps_search_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = uiState.searchQuery,
                                onValueChange = onSearchQueryChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("apps_search_input")
                            )
                        }
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // Simple Filter Pills: All | System | User | Locked
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item {
                        LiquidGlassFilterPill(
                            label = "${stringResource(R.string.filter_all)} (${uiState.installedApps.size})",
                            selected = uiState.selectedFilter == AppFilter.ALL,
                            onClick = { onSelectFilter(AppFilter.ALL) },
                            modifier = Modifier.testTag("filter_all")
                        )
                    }
                    item {
                        LiquidGlassFilterPill(
                            label = "${stringResource(R.string.filter_system)} (${uiState.systemAppCount})",
                            selected = uiState.selectedFilter == AppFilter.SYSTEM,
                            onClick = { onSelectFilter(AppFilter.SYSTEM) },
                            modifier = Modifier.testTag("filter_system")
                        )
                    }
                    item {
                        LiquidGlassFilterPill(
                            label = "${stringResource(R.string.filter_user)} (${uiState.userAppCount})",
                            selected = uiState.selectedFilter == AppFilter.USER,
                            onClick = { onSelectFilter(AppFilter.USER) },
                            modifier = Modifier.testTag("filter_user")
                        )
                    }
                    item {
                        LiquidGlassFilterPill(
                            label = "${stringResource(R.string.filter_locked)} (${uiState.totalLockedCount})",
                            selected = uiState.selectedFilter == AppFilter.LOCKED,
                            onClick = { onSelectFilter(AppFilter.LOCKED) },
                            modifier = Modifier.testTag("filter_locked")
                        )
                    }
                }
            }

            if (uiState.isScanningApps && uiState.installedApps.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else if (filteredApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = stringResource(R.string.apps_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.apps_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = filteredApps,
                        key = { it.packageName },
                        contentType = { "app_row" }
                    ) { appInfo ->
                        val isLocked = appInfo.packageName in uiState.effectiveLockedPackages
                        GlassAppRow(
                            appInfo = appInfo,
                            isLocked = isLocked,
                            scanner = scanner,
                            onToggle = { checked -> onToggleAppLock(appInfo, checked) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassAppRow(
    appInfo: InstalledAppInfo,
    isLocked: Boolean,
    scanner: InstalledAppsScanner,
    onToggle: (Boolean) -> Unit
) {
    LiquidGlassCard(
        shape = RoundedCornerShape(20.dp),
        accentBorder = if (isLocked) MaterialTheme.colorScheme.primary else null,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(!isLocked) }
            .testTag("app_row_${appInfo.packageName}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AppIconView(
                packageName = appInfo.packageName,
                label = appInfo.label,
                scanner = scanner,
                size = 44.dp
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = appInfo.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (appInfo.isSystemApp) {
                        SystemAppBadge()
                    }
                }
                Text(
                    text = appInfo.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Switch(
                checked = isLocked,
                onCheckedChange = onToggle,
                thumbContent = {
                    Icon(
                        imageVector = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = if (isLocked) "Locked" else "Unlocked",
                        modifier = Modifier.size(14.dp)
                    )
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    checkedIconColor = MaterialTheme.colorScheme.primary,
                    uncheckedIconColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.testTag("app_lock_switch_${appInfo.packageName}")
            )
        }
    }
}
