/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cryndal.chat.data.local.ThemeMode

private val CryndalDarkScheme = darkColorScheme(
    primary = CryndalMint,
    onPrimary = ObsidianBg,
    primaryContainer = Color(0xFF063D31),
    onPrimaryContainer = Color(0xFF9DFCE1),
    secondary = CryndalCobaltSoft,
    onSecondary = ObsidianBg,
    secondaryContainer = Color(0xFF15294A),
    onSecondaryContainer = Color(0xFFD5E4FF),
    tertiary = CryndalEmerald,
    onTertiary = ObsidianBg,
    background = ObsidianBg,
    onBackground = TextDarkPrimary,
    surface = ObsidianSurface,
    onSurface = TextDarkPrimary,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = TextDarkSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceElevated,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    outline = ObsidianOutline,
    outlineVariant = Color(0xFF1D2836),
    error = CryndalCrimson,
    onError = Color.White,
    errorContainer = Color(0xFF451217),
    onErrorContainer = Color(0xFFFFDADA)
)

private val CryndalLightScheme = lightColorScheme(
    primary = Color(0xFF008F6E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC4FAEA),
    onPrimaryContainer = Color(0xFF00382B),
    secondary = CryndalCobalt,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF0F2952),
    tertiary = CryndalEmerald,
    onTertiary = Color.White,
    background = FrostBg,
    onBackground = TextLightPrimary,
    surface = FrostSurface,
    onSurface = TextLightPrimary,
    surfaceVariant = FrostSurfaceElevated,
    onSurfaceVariant = TextLightSecondary,
    surfaceContainerLowest = FrostSurface,
    surfaceContainerLow = FrostBg,
    surfaceContainer = FrostSurfaceElevated,
    surfaceContainerHigh = FrostSurfaceHigh,
    outline = FrostOutline,
    outlineVariant = Color(0xFFE2E8F0),
    error = CryndalCrimson,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

val CryndalShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun CryndalChatTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (useDark) CryndalDarkScheme else CryndalLightScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = CryndalTypography,
        shapes = CryndalShapes,
        content = content
    )
}
