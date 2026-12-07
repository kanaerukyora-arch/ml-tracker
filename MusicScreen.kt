package com.mltracker

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

private val AMBER = Color(0xFFFBBF24)

private fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun Cover(url: String, size: Dp) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.size(size).clip(shape).background(Color(0x33FFFFFF)),
        contentAlignment = Alignment.Center
    ) {
        if (url.isBlank()) {
            Text("♪", fontSize = (size.value / 2).sp, color = SOFT)
        } else {
            AsyncImage(
                model = url, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun Badge(full: Boolean) {
    val c = if (full) GREEN else AMBER
    Text(
        if (full) "PENUH" else "PREVIEW 30 DTK",
        fontSize = 9.sp, color = c, fontWeight = FontWeight.Bold,
        modifier = Modifier.border(1.dp, c, RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 1.dp)
    )
}

@Composable
private fun GlyphButton(text: String, size: Int = 20, color: Color = Color.White, onClick: () -> Unit) {
    Text(
        text, fontSize = size.sp, color = color, textAlign = TextAlign.Center,
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp)
    )
}

@Composable
private fun TrackRow(t: Track, onAdd: (Track) -> Unit, onRemove: (() -> Unit)? = null, queue: List<Track>? = null) {
    val ctx = LocalContext.current
    val isCur = MusicPlayer.current.value?.key == t.key
    val rev = MusicStore.rev.intValue
    val loved = remember(rev, t.key) { MusicStore.isLoved(ctx, t.key) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable { MusicPlayer.play(ctx, t, queue ?: listOf(t)) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(t.cover, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, color = if (isCur) GREEN else Color.White
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Badge(t.full)
                Spacer(Modifier.width(6.dp))
                Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = SOFT)
            }
        }
        GlyphButton(if (loved) "♥" else "♡", 20, if (loved) Color(0xFFF472B6) else SOFT) { MusicStore.toggleLove(ctx, t) }
        GlyphButton("＋", 20, SOFT) { onAdd(t) }
        if (onRemove != null) GlyphButton("✕", 16, SOFT) { onRemove() }
    }
}

// ---------------------------------------------------------------------------
// Layar utama
// ---------------------------------------------------------------------------

@Composable
fun MusicScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var showNow by remember { mutableStateOf(false) }
    var addTarget by remember { mutableStateOf<Track?>(null) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Track>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { MusicPlayer.init(ctx) }
    BackHandler(enabled = showNow) { showNow = false }

    val err = MusicPlayer.error.value
    LaunchedEffect(err) {
        if (err != null) {
            Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show()
            MusicPlayer.error.value = null
        }
    }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            results = emptyList(); loading = false; searched = false
            return@LaunchedEffect
        }
        delay(600)
        loading = true
        val r = MusicApi.search(q)
        results = r
        searched = true
        loading = false
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ Back", color = SOFT) }
                Spacer(Modifier.weight(1f))
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("Lexiaa Music", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("Gratis, tanpa iklan. Putar penuh dari banyak sumber.", color = SOFT, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Beranda", "Cari", "Koleksi").forEachIndexed { i, label ->
                    val sel = tab == i
                    val shape = RoundedCornerShape(50)
                    Text(
                        label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        color = if (sel) Color.White else SOFT,
                        modifier = Modifier.clip(shape)
                            .background(if (sel) Color(0xFF4C2A9A) else CARD)
                            .border(1.dp, EDGE, shape)
                            .clickable { tab = i }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> MusicHome(onAdd = { addTarget = it })
                    1 -> MusicSearch(
                        query = query, onQuery = { query = it }, results = results,
                        loading = loading, searched = searched, onAdd = { addTarget = it }
                    )
                    else -> MusicLibrary(onAdd = { addTarget = it })
                }
            }
            MiniPlayer(onOpen = { showNow = true })
        }
        if (showNow && MusicPlayer.current.value != null) NowPlaying(onClose = { showNow = false }, onAdd = { addTarget = it })
        addTarget?.let { t -> AddToPlaylistDialog(t) { addTarget = null } }
    }
}

// ---------------------------------------------------------------------------
// Beranda: sering diputar, jelajah genre, trending
// ---------------------------------------------------------------------------

private val GENRE_CHIPS = listOf("Pop", "Rock", "Electronic", "Hip-Hop", "Lo-Fi", "Jazz", "Ambient", "Classical", "Metal", "Folk")

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
}

@Composable
private fun MusicHome(onAdd: (Track) -> Unit) {
    val ctx = LocalContext.current
    val rev = MusicStore.rev.intValue
    val top = remember(rev) { MusicStore.topPlayed(ctx, 8) }
    var trending by remember { mutableStateOf<List<Track>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var genreSel by remember { mutableStateOf<String?>(null) }
    var genreList by remember { mutableStateOf<List<Track>>(emptyList()) }
    var genreLoading by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        trending = MusicApi.trending()
        loading = false
    }
    LaunchedEffect(genreSel) {
        val g = genreSel
        if (g == null) {
            genreList = emptyList()
        } else {
            genreLoading = true
            genreList = MusicApi.byGenre(g)
            genreLoading = false
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        if (top.isNotEmpty()) {
            item { SectionTitle("Sering diputar") }
            items(top) { t -> TrackRow(t, onAdd) }
        }
        item { SectionTitle("Jelajah genre") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                items(GENRE_CHIPS) { g ->
                    val sel = genreSel == g
                    val shape = RoundedCornerShape(50)
                    Text(
                        g, fontSize = 13.sp, color = if (sel) Color.White else SOFT,
                        modifier = Modifier.clip(shape)
                            .background(if (sel) Color(0xFF4C2A9A) else CARD)
                            .border(1.dp, EDGE, shape)
                            .clickable { genreSel = if (sel) null else g }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
        if (genreSel != null) {
            if (genreLoading) item { Text("Memuat…", color = SOFT, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) }
            else if (genreList.isEmpty()) item { Text("Belum ada lagu untuk genre ini.", color = SOFT, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) }
            else items(genreList) { t -> TrackRow(t, onAdd, queue = genreList) }
        }
        item { SectionTitle("Lagi ramai") }
        if (loading) item { Text("Memuat…", color = SOFT, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) }
        else if (trending.isEmpty()) item { Text("Tidak bisa memuat lagu. Cek koneksi internet.", color = SOFT, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) }
        else items(trending) { t -> TrackRow(t, onAdd, queue = trending) }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

// ---------------------------------------------------------------------------
// Cari
// ---------------------------------------------------------------------------

@Composable
private fun MusicSearch(
    query: String, onQuery: (String) -> Unit, results: List<Track>,
    loading: Boolean, searched: Boolean, onAdd: (Track) -> Unit
) {
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = query, onValueChange = onQuery, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Cari judul, artis, atau lirik…", color = SOFT) },
            shape = RoundedCornerShape(50),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            trailingIcon = {
                if (query.isNotEmpty()) {
                    Text("✕", color = SOFT, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onQuery("") }.padding(12.dp))
                }
            }
        )
        Spacer(Modifier.height(6.dp))
        when {
            loading -> Text("Mencari di semua sumber…", color = SOFT, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
            searched && results.isEmpty() -> Text("Tidak ada hasil. Coba kata lain.", color = SOFT, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
            !searched -> Text(
                "Ketik minimal 2 huruf. Salah ketik pun tetap dicari.",
                color = SOFT, fontSize = 13.sp, modifier = Modifier.padding(8.dp)
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(results) { t -> TrackRow(t, onAdd) }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

// ---------------------------------------------------------------------------
// Koleksi: love + playlist
// ---------------------------------------------------------------------------

@Composable
private fun MusicLibrary(onAdd: (Track) -> Unit) {
    val ctx = LocalContext.current
    val rev = MusicStore.rev.intValue
    val loves = remember(rev) { MusicStore.loves(ctx) }
    val lists = remember(rev) { MusicStore.playlists(ctx) }
    var open by remember { mutableStateOf<String?>(null) }
    var showNew by remember { mutableStateOf(false) }

    if (showNew) NewPlaylistDialog(onDismiss = { showNew = false }) { name ->
        if (!MusicStore.createPlaylist(ctx, name)) Toast.makeText(ctx, "Nama kosong atau sudah dipakai", Toast.LENGTH_SHORT).show()
        showNew = false
    }

    val o = open
    if (o != null) {
        val isLove = o == MusicStore.LOVE
        val tracks = if (isLove) loves else (lists.firstOrNull { it.name == o }?.tracks ?: emptyList())
        BackHandler { open = null }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { open = null }) { Text("‹ Koleksi", color = SOFT) }
                    Spacer(Modifier.weight(1f))
                    if (!isLove) TextButton(onClick = { MusicStore.deletePlaylist(ctx, o); open = null }) { Text("Hapus playlist", color = Color(0xFFF87171)) }
                }
                Text(if (isLove) "♥ Lagu yang disukai" else o, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${tracks.size} lagu", color = SOFT, fontSize = 12.sp)
                if (tracks.isNotEmpty()) {
                    TextButton(onClick = { MusicPlayer.play(ctx, tracks[0], tracks) }) { Text("▶  Putar semua", color = GREEN, fontWeight = FontWeight.Bold) }
                }
            }
            if (tracks.isEmpty()) item { Text("Masih kosong.", color = SOFT, modifier = Modifier.padding(8.dp)) }
            items(tracks) { t ->
                TrackRow(
                    t, onAdd, queue = tracks,
                    onRemove = if (isLove) null else ({ MusicStore.removeFromPlaylist(ctx, o, t.key) })
                )
            }
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Glass(Modifier.fillMaxWidth().clickable { open = MusicStore.LOVE }) {
                Text("♥ Lagu yang disukai", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("${loves.size} lagu", color = SOFT, fontSize = 12.sp)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Playlist", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { showNew = true }) { Text("＋ Playlist baru", color = GREEN) }
            }
        }
        if (lists.isEmpty()) item { Text("Belum ada playlist. Buat satu, lalu tambahkan lagu lewat tombol ＋.", color = SOFT, fontSize = 13.sp) }
        items(lists) { p ->
            Glass(Modifier.fillMaxWidth().clickable { open = p.name }) {
                Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("${p.tracks.size} lagu", color = SOFT, fontSize = 12.sp)
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun NewPlaylistDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playlist baru") },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                placeholder = { Text("Nama playlist") }
            )
        },
        confirmButton = { TextButton(onClick = { onCreate(name) }) { Text("Buat") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

@Composable
private fun AddToPlaylistDialog(t: Track, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val rev = MusicStore.rev.intValue
    val lists = remember(rev) { MusicStore.playlists(ctx) }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tambah ke playlist") },
        text = {
            Column {
                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                if (lists.isEmpty()) Text("Belum ada playlist. Buat di bawah.", fontSize = 13.sp)
                lists.forEach { p ->
                    Text(
                        "${p.name}  (${p.tracks.size})",
                        modifier = Modifier.fillMaxWidth().clickable {
                            MusicStore.addToPlaylist(ctx, p.name, t)
                            Toast.makeText(ctx, "Ditambahkan ke ${p.name}", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }.padding(vertical = 10.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                    placeholder = { Text("Playlist baru") }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val n = name.trim()
                if (n.isNotEmpty()) {
                    MusicStore.createPlaylist(ctx, n)
                    MusicStore.addToPlaylist(ctx, n, t)
                    Toast.makeText(ctx, "Ditambahkan ke $n", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            }) { Text("Buat & tambah") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Tutup") } }
    )
}

// ---------------------------------------------------------------------------
// Mini player + Now Playing
// ---------------------------------------------------------------------------

@Composable
private fun MiniPlayer(onOpen: () -> Unit) {
    val t = MusicPlayer.current.value ?: return
    val playing = MusicPlayer.playing.value
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(shape).background(Color(0xEE1A1240)).border(1.dp, EDGE, shape)
            .clickable(onClick = onOpen).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(t.cover, 44.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (MusicPlayer.buffering.value) "Memuat…" else t.artist,
                maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = SOFT
            )
        }
        GlyphButton(if (playing) "❚❚" else "▶", 20) { MusicPlayer.toggle() }
        GlyphButton("▶|", 18) { MusicPlayer.next() }
    }
}

@Composable
private fun NowPlaying(onClose: () -> Unit, onAdd: (Track) -> Unit) {
    val ctx = LocalContext.current
    val t = MusicPlayer.current.value ?: return
    val playing = MusicPlayer.playing.value
    val rev = MusicStore.rev.intValue
    val loved = remember(rev, t.key) { MusicStore.isLoved(ctx, t.key) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragVal by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        while (true) {
            val c = MusicPlayer.controller
            if (c != null && !dragging) {
                pos = c.currentPosition.coerceAtLeast(0L)
                dur = if (c.duration > 0) c.duration else 0L
            }
            delay(500)
        }
    }
    val total = if (dur > 0) dur else t.durationMs

    Column(
        Modifier.fillMaxSize().background(Color(0xF20B0720))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick = onClose) { Text("⌄ Tutup", color = SOFT) }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(0.82f).aspectRatio(1f)) { Cover(t.cover, 400.dp) }
        Spacer(Modifier.height(20.dp))
        Text(t.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Spacer(Modifier.height(2.dp))
        Text(t.artist, fontSize = 14.sp, color = SOFT, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Badge(t.full)
            Spacer(Modifier.width(8.dp))
            Text("Sumber: ${t.source}", fontSize = 11.sp, color = SOFT)
        }
        Spacer(Modifier.height(14.dp))
        Slider(
            value = if (dragging) dragVal else if (total > 0) (pos.toFloat() / total).coerceIn(0f, 1f) else 0f,
            onValueChange = { dragging = true; dragVal = it },
            onValueChangeFinished = {
                MusicPlayer.seekTo((dragVal * total).toLong())
                pos = (dragVal * total).toLong()
                dragging = false
            },
            valueRange = 0f..1f
        )
        Row(Modifier.fillMaxWidth()) {
            Text(fmtTime(if (dragging) (dragVal * total).toLong() else pos), fontSize = 11.sp, color = SOFT)
            Spacer(Modifier.weight(1f))
            Text(fmtTime(total), fontSize = 11.sp, color = SOFT)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlyphButton(if (loved) "♥" else "♡", 26, if (loved) Color(0xFFF472B6) else SOFT) { MusicStore.toggleLove(ctx, t) }
            GlyphButton("|◀", 24) { MusicPlayer.previous() }
            GlyphButton(if (playing) "❚❚" else "▶", 34, GREEN) { MusicPlayer.toggle() }
            GlyphButton("▶|", 24) { MusicPlayer.next() }
            GlyphButton("＋", 26, SOFT) { onAdd(t) }
        }
        if (MusicPlayer.buffering.value) Text("Memuat…", fontSize = 12.sp, color = SOFT)
        if (!t.full) {
            Spacer(Modifier.height(10.dp))
            Text("Ini hanya preview 30 detik. Dengarkan lengkap di:", fontSize = 12.sp, color = SOFT, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val q = Uri.encode("${t.title} ${t.artist}")
                TextButton(onClick = { openUrl(ctx, "https://open.spotify.com/search/$q") }) { Text("Spotify", color = GREEN) }
                TextButton(onClick = { openUrl(ctx, "https://music.youtube.com/search?q=$q") }) { Text("YouTube Music", color = GREEN) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Lagu berikutnya otomatis dipilih dari genre yang sama.", fontSize = 11.sp, color = SOFT, textAlign = TextAlign.Center)
    }
}

private fun openUrl(ctx: android.content.Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(ctx, "Tidak bisa membuka tautan", Toast.LENGTH_SHORT).show()
    }
}
