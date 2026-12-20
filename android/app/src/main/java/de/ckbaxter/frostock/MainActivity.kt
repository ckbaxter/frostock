package de.ckbaxter.frostock

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import de.ckbaxter.frostock.ui.AppRoot
import de.ckbaxter.frostock.ui.LocalContainer

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as FrostockApp).container
        setContent {
            val dark = when (container.prefs.theme) {
                "hell" -> false
                "dunkel" -> true
                else -> isSystemInDarkTheme()
            }
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF),
                        android.graphics.Color.argb(0x80, 0x1B, 0x1B, 0x1B),
                    ) { dark },
                )
                onDispose {}
            }
            val scheme = if (dark) DarkScheme else LightScheme
            MaterialTheme(colorScheme = scheme) {
                CompositionLocalProvider(LocalContainer provides container) {
                    AppRoot()
                }
            }
        }
    }
}

/** Markenfarbe aus dem Icon (#0E4F8B). */
private val Brand = Color(0xFF0E4F8B)

private val LightScheme = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4F5),
    secondary = Color(0xFF3B6E9F),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF9CC4EE),
    onPrimary = Color(0xFF00305A),
    primaryContainer = Brand,
)
