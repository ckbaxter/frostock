package de.ckbaxter.frostock.ui

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Scrollbarer Inhalt eines Dialogs, der zeigt, dass es unten weitergeht: Der Inhalt läuft am unteren Rand aus,
 * darunter steht [hint] mit Pfeil. Ein Tipp darauf blättert weiter.
 *
 * Die Zeile liegt unter dem Inhalt und verdeckt daher kein Feld, auch nicht bei offener Tastatur. Ihr Platz bleibt am
 * Ende des Inhalts frei, sonst würde der Dialog beim Scrollen springen. Passt alles hinein, entfällt sie.
 */
@Composable
fun ScrollHintColumn(
    hint: String,
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val fade = AlertDialogDefaults.containerColor
    // Vor der ersten Messung ist maxValue Int.MAX_VALUE
    val overflows by remember { derivedStateOf { scroll.maxValue in 1 until Int.MAX_VALUE } }

    Column(modifier) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .drawWithContent {
                    drawContent()
                    if (overflows && scroll.canScrollForward) {
                        val h = 32.dp.toPx().coerceAtMost(size.height)
                        val top = size.height - h
                        drawRect(
                            brush = Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade), startY = top, endY = size.height),
                            topLeft = Offset(0f, top),
                            size = Size(size.width, h),
                        )
                    }
                }
                .verticalScroll(scroll),
            verticalArrangement = verticalArrangement,
            content = content,
        )
        if (overflows) {
            Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(40.dp)) {
                if (scroll.canScrollForward) {
                    FilledTonalButton(
                        onClick = { scope.launch { scroll.animateScrollBy(scroll.viewportSize * 0.8f) } },
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text(hint)
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
                    }
                }
            }
        }
    }
}
