package de.ckbaxter.frostock

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
            val scheme = if (androidx.compose.foundation.isSystemInDarkTheme()) DarkScheme else LightScheme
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
