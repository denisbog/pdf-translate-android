package com.denisbog.pdftranslate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.denisbog.pdftranslate.ActiveCard
import com.denisbog.pdftranslate.Stage
import com.denisbog.pdftranslate.translate.languageName

/** The translation card, styled like the paragraph it belongs to (serif, its leading). */
@Composable
fun TranslationCard(
    card: ActiveCard,
    translation: String?,
    stage: Stage?,
    darkTheme: Boolean,
    maxCardHeight: Dp,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    val accent = if (darkTheme) Palette.AccentDark else Palette.AccentLight
    val cardColor = if (darkTheme) Palette.CardDark else Palette.CardLight
    val maxTextHeight = (maxCardHeight - 86.dp).coerceAtLeast(80.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        shape = RoundedCornerShape(14.dp),
        color = cardColor,
        shadowElevation = 10.dp,
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(accent)
            )
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Translation · ${languageName(card.target)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close translation", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxTextHeight)
                        .verticalScroll(rememberScrollState())
                ) {
                    when {
                        translation != null -> {
                            val base = (card.size * 1.1f + 6f).coerceIn(15f, 22f).sp
                            val lead = (base.value * card.lineSpacing.coerceIn(1.1f, 1.7f)).sp
                            Text(
                                translation,
                                fontFamily = FontFamily.Serif,
                                fontSize = base,
                                lineHeight = lead,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                        stage is Stage.Translating -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = accent)
                            Spacer(Modifier.width(10.dp))
                            Text("Translating…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        stage is Stage.Failed -> Column {
                            Text(
                                "Translation failed: ${stage.error}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Palette.Error,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = onRetry) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry")
                                }
                                Text(
                                    "Check the Mistral API key in the options.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        else -> {
                            Text(
                                "Tap the paragraph again to translate it.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
