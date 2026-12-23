package ua.ami.shiftplan.ui.theme

import androidx.compose.ui.graphics.Color

// Core chrome inspired by Shifter reference: dark slate header + teal accents + crimson edit states
val HeaderSlate = Color(0xFF262B30)
val HeaderSlateDark = Color(0xFF1E2226)
val BrandPrimary = Color(0xFF009B85) // Crisp emerald teal
val BrandOnPrimary = Color(0xFFFFFFFF)
val BrandPrimaryContainer = Color(0xFFD6F2EC)
val BrandOnPrimaryContainer = Color(0xFF053830)

val BrandSecondary = Color(0xFF262B30)
val BrandOnSecondary = Color(0xFFFFFFFF)
val BrandSecondaryContainer = Color(0xFFE5E7EB)
val BrandOnSecondaryContainer = Color(0xFF111827)

val BrandTertiary = Color(0xFFD32F2F) // Signature red for Edit / Exit / Today / Delete
val BrandOnTertiary = Color(0xFFFFFFFF)
val BrandTertiaryContainer = Color(0xFFFEE2E2)
val BrandOnTertiaryContainer = Color(0xFF7F1D1D)

val SurfaceBackground = Color(0xFFF2F3F5)
val SurfaceCard = Color(0xFFFFFFFF)
val SurfaceVariantLight = Color(0xFFEAECEF)
val SurfaceContainerLow = Color(0xFFF5F6F8)
val SurfaceContainerHigh = Color(0xFFE2E5E9)

val TextPrimary = Color(0xFF111827)
val TextSecondary = Color(0xFF4B5563)
val OutlineSubtle = Color(0xFFD4D7DC)
val OutlineStrong = Color(0xFF9CA3AF)

val ErrorRed = Color(0xFFD32F2F)
val ErrorContainerLight = Color(0xFFFEE2E2)
val HolidayAccent = Color(0xFFD97706)
val WeekendHeader = Color(0xFF374151)
val TodayRed = Color(0xFFD32F2F)
val MonthOutlineBlack = Color(0xFF181A1D)
val EditRangeScrim = Color(0x8A1F2428)

// Clean high-legibility pastel + vivid shift palette matching reference style
val ShiftPaletteColors: List<Long> = listOf(
    0xFFFFF176L, // Butter Yellow (Morning)
    0xFFF48FB1L, // Soft Rose Pink (Afternoon)
    0xFF4DB6ACL, // Mint Teal (Night)
    0xFFCE93D8L, // Soft Lavender (Split / Special)
    0xFFA5D6A7L, // Soft Sage Green (Day off)
    0xFF81D4FAL, // Sky Blue (Birthday)
    0xFFFFAB91L, // Soft Peach (Holiday)
    0xFFEF9A9AL, // Soft Coral (Sick leave)
    0xFF4CAF50L, // Vivid Green
    0xFF2196F3L, // Vivid Blue
    0xFF5C6BC0L, // Indigo
    0xFFFFB300L, // Amber
    0xFFFF7043L, // Deep Orange
    0xFF26A69AL, // Teal
    0xFFBCAAA4L, // Warm Taupe
    0xFFCFD8DCL, // Soft Slate
)
