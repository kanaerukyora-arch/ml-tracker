package com.mltracker

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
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

private class Feature(val title: String, val desc: String, val closed: Boolean = false, val live: Boolean = false, val id: String = "")

private val FEATURES = listOf(
    Feature("HD Status Video", "Keep your video sharp when posting to WhatsApp Status.", closed = true),
    Feature("Kalender", "Tanggal, hari libur, dan tanggal penting.", live = true),
    Feature("Lexiaa Widget", "Widget jam real-time dengan banyak tema.", live = true, id = "widget"),
    Feature("Virtual Pet", "Pelihara Mochi, kucing lucu yang bisa diajak main.", live = true, id = "pet"),
    Feature("Game", "Mini game seru: Lari Wajah dan Gabung Foto.", live = true, id = "game"),
    Feature("Lexiaa Music", "Musik tanpa iklan dari YouTube Music: cari, love, playlist, putar di latar belakang, putar otomatis.", live = true, id = "music"),
    Feature("Lexiaa Kuota", "Pantau sisa kuota XL otomatis + alarm peringatan saat kuota menipis.", live = true, id = "kuota")
)

private val CLOSED_RED = Color(0xFFF87171)

/** HD Status Video sudah ditutup: kartunya tetap tampil, tapi cuma memunculkan popup ini. */
@Composable
private fun ClosedDialog(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Glass(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Project Discontinued", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = CLOSED_RED)
                Spacer(Modifier.height(6.dp))
                Text(
                    "HD Status Video is no longer in development.",
                    fontSize = 14.sp, color = SOFT, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Button(onClick = onClose) { Text("OK") }
            }
        }
    }
}

@Composable
fun ExploreScreen(onBack: () -> Unit, onKalender: () -> Unit, onWidget: () -> Unit, onPet: () -> Unit, onGame: () -> Unit, onMusic: () -> Unit, onKuota: () -> Unit) {
    var showClosed by remember { mutableStateOf(false) }
    if (showClosed) ClosedDialog { showClosed = false }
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
                Glass(
                    Modifier.fillMaxWidth()
                        .then(
                            when {
                                f.closed -> Modifier.clickable { showClosed = true }
                                f.live -> Modifier.clickable {
                                    when (f.id) { "widget" -> onWidget(); "pet" -> onPet(); "game" -> onGame(); "music" -> onMusic(); "kuota" -> onKuota(); else -> onKalender() }
                                }
                                else -> Modifier.alpha(0.6f)
                            }
                        )
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${i + 1}. ${f.title}", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (f.closed) "Discontinued" else f.desc,
                                fontSize = 13.sp, color = if (f.closed) CLOSED_RED else if (f.live) SOFT else GREEN
                            )
                        }
                        if (f.closed || f.live) Text("›", fontSize = 24.sp, color = SOFT)
                    }
                }
            }
        }
    }
}
