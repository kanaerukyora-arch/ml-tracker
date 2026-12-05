package com.mltracker

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Tombol kecil di pojok kanan atas Beranda. */
@Composable
fun ExploreButton(onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).background(CARD).border(1.dp, EDGE, shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("✦", fontSize = 13.sp, color = SOFT)
        Spacer(Modifier.width(6.dp))
        Text("Explore Features", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

private class Feature(val title: String, val desc: String, val page: Int?)

private val FEATURES = listOf(
    Feature("HD Status Video", "Keep your video sharp when posting to WhatsApp Status.", 2),
    Feature("Feature 2", "Coming Soon", null),
    Feature("Feature 3", "Coming Soon", null),
    Feature("Feature 4", "Coming Soon", null),
    Feature("Feature 5", "Coming Soon", null),
    Feature("Feature 6", "Coming Soon", null)
)

/** onOpen(page): 2 = HD Status Video. */
@Composable
fun ExploreScreen(onBack: () -> Unit, onOpen: (Int) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { TextButton(onClick = onBack) { Text("‹ Back", color = SOFT) } }
        item {
            Text("Explore Features", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("More tools for you.", color = SOFT, fontSize = 13.sp)
        }
        FEATURES.forEachIndexed { i, f ->
            item {
                val p = f.page
                Glass(
                    Modifier.fillMaxWidth()
                        .then(if (p != null) Modifier.clickable { onOpen(p) } else Modifier.alpha(0.6f))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${i + 1}. ${f.title}", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(2.dp))
                            Text(f.desc, fontSize = 13.sp, color = if (p != null) SOFT else GREEN)
                        }
                        if (p != null) Text("›", fontSize = 24.sp, color = SOFT)
                    }
                }
            }
        }
    }
}
