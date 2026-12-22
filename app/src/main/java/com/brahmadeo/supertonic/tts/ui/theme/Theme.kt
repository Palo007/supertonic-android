package com.brahmadeo.supertonic.tts.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private fun dark(primary: Color, secondary: Color) = darkColorScheme(
    primary = primary, secondary = secondary, tertiary = Teal80, surface = SurfaceDark, surfaceContainer = SurfaceContainerDark
)

private fun light(primary: Color, secondary: Color) = lightColorScheme(
    primary = primary, secondary = secondary, tertiary = Teal40, surface = SurfaceLight, surfaceContainer = SurfaceContainerLight
)

private val DarkColorScheme = dark(Indigo80, IndigoGrey80)
private val LightColorScheme = light(Indigo40, IndigoGrey40)
private val FemaleDarkColorScheme = dark(Pink80, PinkGrey80)
private val FemaleLightColorScheme = light(Pink40, Pink40)
private val MaleDarkColorScheme = dark(Blue80, BlueGrey80)
private val MaleLightColorScheme = light(Blue40, BlueGrey40)

/** Built-in voices are F1.json to M5.json, optionally followed by the mix ("a;b;0.5"). Own voices may start with F or M too. */
private val BUILT_IN_VOICE = Regex("([FM])\\d\\.json(;.*)?")

@Composable
fun SupertonicTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    voiceFile: String? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val effectiveVoiceFile = voiceFile ?: remember(voiceFile) {
        context.getSharedPreferences("SupertonicPrefs", android.content.Context.MODE_PRIVATE)
            .getString("selected_voice", "F3.json")
    }

    val gender = effectiveVoiceFile?.substringAfterLast('/')?.let { BUILT_IN_VOICE.matchEntire(it)?.groupValues?.get(1) }
    val colorScheme = when {
        gender == "F" -> if (darkTheme) FemaleDarkColorScheme else FemaleLightColorScheme
        gender == "M" -> if (darkTheme) MaleDarkColorScheme else MaleLightColorScheme
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            window?.let {
                val controller = WindowCompat.getInsetsController(it, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = ExpressiveShapes,
        typography = Typography,
        content = content
    )
}
