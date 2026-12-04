package com.musictime

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

const val FAV = "Favorieten"
const val RECENT = "Recent toegevoegd"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF9D8CFF), background = Color(0xFF0D0D12),
                surface = Color(0xFF16161D), onBackground = Color.White, onSurface = Color.White)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App() }
            }
        }
    }
}

private fun fmt(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

@Composable
fun Art(model: Any?, size: Dp? = null, modifier: Modifier = Modifier) {
    val ph = rememberVectorPainter(Icons.Default.MusicNote)
    AsyncImage(model, null, (if (size != null) modifier.size(size) else modifier)
        .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface),
        placeholder = ph, error = ph, contentScale = ContentScale.Crop)
}

class Actions(val next: (Song) -> Unit, val queue: (Song) -> Unit, val add: (Song) -> Unit, val fav: (Song) -> Unit, val isFav: (Song) -> Boolean)
class Entry(val title: String, val sub: String, val songs: List<Song>, val icon: ImageVector? = null)

@Composable
fun App() {
    val ctx = LocalContext.current
    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    fun has() = ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = has() }
    val request = { launcher.launch(if (Build.VERSION.SDK_INT >= 33) arrayOf(perm, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(perm)) }
    LaunchedEffect(Unit) { if (!granted) request() }
    if (!granted) {
        Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Music Time", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(12.dp))
            Text("Geef toegang tot je muziekbestanden zodat de app je nummers kan vinden.")
            Spacer(Modifier.height(20.dp))
            Button({ request() }) { Text("Toegang geven") }
        }
        return
    }

    var songs by remember { mutableStateOf(emptyList<Song>()) }
    var refresh by remember { mutableStateOf(0) }
    LaunchedEffect(refresh) { songs = withContext(Dispatchers.IO) { scanMusic(ctx) } }

    val store = remember { PlaylistStore(ctx) }
    var pls by remember { mutableStateOf(store.all()) }
    fun savePls(m: Map<String, List<Long>>) { pls = m; store.save(m) }
    fun isFav(s: Song) = pls[FAV].orEmpty().contains(s.id)
    fun toggleFav(s: Song) { val f = pls[FAV].orEmpty(); savePls(pls + (FAV to if (f.contains(s.id)) f - s.id else f + s.id)) }

    var player by remember { mutableStateOf<Player?>(null) }
    var media by remember { mutableStateOf<MediaItem?>(null) }
    var queue by remember { mutableStateOf(emptyList<MediaItem>()) }
    var cur by remember { mutableStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var shuffle by remember { mutableStateOf(false) }
    var rep by remember { mutableStateOf(Player.REPEAT_MODE_OFF) }
    var pos by remember { mutableStateOf(0L) }
    var dur by remember { mutableStateOf(0L) }
    fun sync(p: Player) {
        media = p.currentMediaItem; playing = p.isPlaying; shuffle = p.shuffleModeEnabled; rep = p.repeatMode
        dur = p.duration.coerceAtLeast(0); cur = p.currentMediaItemIndex
        queue = List(p.mediaItemCount) { p.getMediaItemAt(it) }
    }

    DisposableEffect(Unit) {
        val f = MediaController.Builder(ctx, SessionToken(ctx, ComponentName(ctx, PlayerService::class.java))).buildAsync()
        var l: Player.Listener? = null
        f.addListener({
            val p = f.get(); player = p; sync(p)
            l = object : Player.Listener { override fun onEvents(pl: Player, e: Player.Events) = sync(pl) }
            p.addListener(l!!)
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { l?.let { player?.removeListener(it) }; MediaController.releaseFuture(f) }
    }
    LaunchedEffect(player) { while (true) { player?.let { pos = it.currentPosition; dur = it.duration.coerceAtLeast(0) }; delay(500) } }

    var sleepEnd by remember { mutableStateOf(0L) }
    LaunchedEffect(sleepEnd) {
        if (sleepEnd > 0) { delay((sleepEnd - System.currentTimeMillis()).coerceAtLeast(0)); player?.pause(); sleepEnd = 0 }
    }

    fun item(s: Song) = MediaItem.Builder().setMediaId(s.id.toString()).setUri(s.uri).setMediaMetadata(
        MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist).setAlbumTitle(s.album).setArtworkUri(s.art).build()).build()
    fun play(list: List<Song>, index: Int, shuf: Boolean? = null) {
        val p = player ?: return
        p.setMediaItems(list.map { item(it) }, index, 0L)
        if (shuf != null) p.shuffleModeEnabled = shuf
        p.prepare(); p.play()
    }
    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()
    fun playNext(s: Song) { val p = player ?: return
        if (p.mediaItemCount == 0) play(listOf(s), 0) else { p.addMediaItem(p.currentMediaItemIndex + 1, item(s)); toast("Wordt hierna afgespeeld") } }
    fun addQueue(s: Song) { val p = player ?: return
        if (p.mediaItemCount == 0) play(listOf(s), 0) else { p.addMediaItem(item(s)); toast("Toegevoegd aan wachtrij") } }

    var tab by remember { mutableStateOf(0) }
    var detail by remember { mutableStateOf<Pair<String, List<Song>>?>(null) }
    var showNow by remember { mutableStateOf(false) }
    var showEq by remember { mutableStateOf(false) }
    var addSong by remember { mutableStateOf<Song?>(null) }
    var newList by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf<String?>(null) }

    BackHandler(showNow) { showNow = false }
    BackHandler(!showNow && search != null) { search = null }
    BackHandler(!showNow && search == null && detail != null) { detail = null }

    val actions = Actions(::playNext, ::addQueue, { addSong = it }, ::toggleFav, ::isFav)

    if (showNow) {
        NowPlaying(player, media, queue, cur, playing, shuffle, rep, pos, dur, media?.mediaId?.toLongOrNull()?.let { id -> pls[FAV].orEmpty().contains(id) } == true,
            sleepEnd > 0, { showNow = false }, { showEq = true },
            { media?.mediaId?.toLongOrNull()?.let { id -> songs.find { it.id == id }?.let(::toggleFav) } },
            { m -> sleepEnd = if (m > 0) System.currentTimeMillis() + m * 60_000L else 0L; toast(if (m > 0) "Slaaptimer: $m min" else "Slaaptimer uit") })
    } else Column(Modifier.fillMaxSize().statusBarsPadding()) {
        val q = search
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (q != null) {
                OutlinedTextField(q, { search = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Zoeken…") })
                IconButton({ search = null }) { Icon(Icons.Default.Close, "Sluiten") }
            } else {
                Text(detail?.first ?: "Music Time", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton({ search = "" }) { Icon(Icons.Default.Search, "Zoeken") }
                IconButton({ val l = detail?.second ?: songs; if (l.isNotEmpty()) play(l, 0, true) }) { Icon(Icons.Default.Shuffle, "Shuffle") }
                IconButton({ refresh++ }) { Icon(Icons.Default.Refresh, "Vernieuwen") }
                IconButton({ showEq = true }) { Icon(Icons.Default.GraphicEq, "Equalizer") }
            }
        }
        if (detail == null && q == null) {
            ScrollableTabRow(tab, containerColor = Color.Transparent, edgePadding = 8.dp) {
                listOf("Albums", "Artiesten", "Mappen", "Lijsten", "Nummers").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
            }
        }
        Box(Modifier.weight(1f)) {
            val d = detail
            if (q != null) {
                val r = songs.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }
                SongList(r, { i -> play(r, i) }, actions)
            } else if (d != null) SongList(d.second, { i -> play(d.second, i) }, actions)
            else when (tab) {
                0 -> Groups(songs.groupBy { it.album }.map { (k, v) -> Entry(k, v.first().artist, v) }) { detail = it.title to it.songs }
                1 -> Groups(songs.groupBy { it.artist }.map { (k, v) -> Entry(k, "${v.map { it.album }.distinct().size} albums", v, Icons.Default.Person) }) { detail = it.title to it.songs }
                2 -> Groups(songs.groupBy { it.folderPath }.map { (k, v) -> Entry(File(k).name, k, v, Icons.Default.Folder) }) { detail = it.title to it.songs }
                3 -> LazyColumn {
                    item { PlRow("Favorieten", Icons.Default.Favorite, pls[FAV].orEmpty().mapNotNull { id -> songs.find { it.id == id } }, null) { detail = FAV to it } }
                    item { PlRow(RECENT, Icons.Default.NewReleases, songs.sortedByDescending { it.added }.take(100), null) { detail = RECENT to it } }
                    items(pls.keys.filter { it != FAV }.toList()) { name ->
                        PlRow(name, Icons.Default.QueueMusic, pls[name].orEmpty().mapNotNull { id -> songs.find { it.id == id } }, { savePls(pls - name) }) { detail = name to it }
                    }
                    item { TextButton({ newList = true }, Modifier.padding(8.dp)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Nieuwe afspeellijst") } }
                }
                else -> SongList(songs, { i -> play(songs, i) }, actions)
            }
        }
        media?.let { m ->
            Column(Modifier.background(MaterialTheme.colorScheme.surface).clickable { showNow = true }.navigationBarsPadding()) {
                LinearProgressIndicator(progress = { if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f }, Modifier.fillMaxWidth().height(2.dp))
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Art(m.mediaMetadata.artworkUri, 48.dp); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.mediaMetadata.title?.toString() ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(m.mediaMetadata.artist?.toString() ?: "", maxLines = 1, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    }
                    IconButton({ player?.seekToPrevious() }) { Icon(Icons.Default.SkipPrevious, "Vorige") }
                    IconButton({ player?.let { if (it.isPlaying) it.pause() else it.play() } }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pauze") }
                    IconButton({ player?.seekToNext() }) { Icon(Icons.Default.SkipNext, "Volgende") }
                }
            }
        }
    }

    if (showEq) EqDialog { showEq = false }
    addSong?.let { s ->
        AlertDialog({ addSong = null }, confirmButton = { TextButton({ addSong = null }) { Text("Sluiten") } }, title = { Text("Toevoegen aan lijst") },
            text = { Column {
                val names = pls.keys.filter { it != FAV }
                if (names.isEmpty()) Text("Maak eerst een afspeellijst bij het tabblad Lijsten.")
                names.forEach { n -> TextButton({ savePls(pls + (n to (pls[n].orEmpty() + s.id).distinct())); addSong = null }) { Text(n) } }
            } })
    }
    if (newList) {
        var name by remember { mutableStateOf("") }
        AlertDialog({ newList = false }, title = { Text("Nieuwe afspeellijst") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Naam") }) },
            confirmButton = { TextButton({ if (name.isNotBlank()) savePls(pls + (name.trim() to emptyList())); newList = false }) { Text("Maken") } },
            dismissButton = { TextButton({ newList = false }) { Text("Annuleren") } })
    }
}

@Composable
fun PlRow(name: String, icon: ImageVector, list: List<Song>, onDelete: (() -> Unit)?, onOpen: (List<Song>) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onOpen(list) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) { Text(name); Text("${list.size} nummers", style = MaterialTheme.typography.bodySmall, color = Color.Gray) }
        if (onDelete != null) IconButton(onDelete) { Icon(Icons.Default.Delete, "Verwijderen") }
    }
}

@Composable
fun SongList(list: List<Song>, onPlay: (Int) -> Unit, a: Actions) {
    if (list.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Geen nummers gevonden") }; return }
    LazyColumn { items(list.size) { i ->
        val s = list[i]
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().clickable { onPlay(i) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(s.art, 48.dp); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${s.artist} · ${s.album}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            }
            Text(fmt(s.duration), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            Box { IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Meer") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Volgende afspelen") }, { menu = false; a.next(s) })
                    DropdownMenuItem({ Text("Toevoegen aan wachtrij") }, { menu = false; a.queue(s) })
                    DropdownMenuItem({ Text("Toevoegen aan lijst") }, { menu = false; a.add(s) })
                    DropdownMenuItem({ Text(if (a.isFav(s)) "Uit favorieten verwijderen" else "Aan favorieten toevoegen") }, { menu = false; a.fav(s) })
                } }
        }
    } }
}

@Composable
fun Groups(entries: List<Entry>, onOpen: (Entry) -> Unit) {
    LazyColumn { items(entries.sortedBy { it.title.lowercase() }) { e ->
        Row(Modifier.fillMaxWidth().clickable { onOpen(e) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (e.icon != null) Box(Modifier.size(56.dp), Alignment.Center) { Icon(e.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp)) }
            else Art(e.songs.firstOrNull()?.art, 56.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${e.sub} · ${e.songs.size} nummers", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            }
        }
    } }
}

@Composable
fun NowPlaying(p: Player?, m: MediaItem?, queue: List<MediaItem>, cur: Int, playing: Boolean, shuffle: Boolean, rep: Int, pos: Long, dur: Long,
               fav: Boolean, sleepOn: Boolean, onClose: () -> Unit, onEq: () -> Unit, onFav: () -> Unit, onSleep: (Int) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var showQ by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Default.KeyboardArrowDown, "Sluiten") }
            Spacer(Modifier.weight(1f))
            IconButton({ showQ = !showQ }) { Icon(Icons.Default.QueueMusic, "Wachtrij", tint = if (showQ) MaterialTheme.colorScheme.primary else Color.White) }
            IconButton(onEq) { Icon(Icons.Default.GraphicEq, "Equalizer") }
            Box { IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Meer") }
                DropdownMenu(menu, { menu = false }) {
                    listOf(15, 30, 60).forEach { mnt -> DropdownMenuItem({ Text("Slaaptimer $mnt min") }, { menu = false; onSleep(mnt) }) }
                    if (sleepOn) DropdownMenuItem({ Text("Slaaptimer uit") }, { menu = false; onSleep(0) })
                    listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { sp -> DropdownMenuItem({ Text("Snelheid ${sp}x") }, { menu = false; p?.setPlaybackSpeed(sp) }) }
                } }
        }
        if (showQ) {
            LazyColumn(Modifier.weight(1f)) { itemsIndexed(queue) { i, it ->
                Row(Modifier.fillMaxWidth().clickable { p?.seekTo(i, 0L); p?.play() }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Art(it.mediaMetadata.artworkUri, 44.dp); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(it.mediaMetadata.title?.toString() ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (i == cur) MaterialTheme.colorScheme.primary else Color.White)
                        Text(it.mediaMetadata.artist?.toString() ?: "", maxLines = 1, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    }
                    IconButton({ p?.removeMediaItem(i) }) { Icon(Icons.Default.Close, "Verwijderen") }
                }
            } }
        } else {
            Spacer(Modifier.height(8.dp))
            Art(m?.mediaMetadata?.artworkUri, null, Modifier.fillMaxWidth().aspectRatio(1f))
            Spacer(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m?.mediaMetadata?.title?.toString() ?: "", style = MaterialTheme.typography.titleLarge, maxLines = 2)
                Text(m?.mediaMetadata?.artist?.toString() ?: "", color = Color.Gray)
            }
            IconButton(onFav) { Icon(if (fav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Favoriet", tint = if (fav) MaterialTheme.colorScheme.primary else Color.White) }
        }
        Slider(drag ?: pos.toFloat(), { drag = it }, valueRange = 0f..dur.coerceAtLeast(1).toFloat(),
            onValueChangeFinished = { drag?.let { p?.seekTo(it.toLong()) }; drag = null })
        Row(Modifier.fillMaxWidth()) { Text(fmt((drag ?: pos.toFloat()).toLong()), style = MaterialTheme.typography.bodySmall); Spacer(Modifier.weight(1f)); Text(fmt(dur), style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            IconButton({ p?.shuffleModeEnabled = !shuffle }) { Icon(Icons.Default.Shuffle, "Shuffle", tint = if (shuffle) MaterialTheme.colorScheme.primary else Color.Gray) }
            IconButton({ p?.seekToPrevious() }) { Icon(Icons.Default.SkipPrevious, "Vorige", Modifier.size(36.dp)) }
            FilledIconButton({ p?.let { if (it.isPlaying) it.pause() else it.play() } }, Modifier.size(68.dp)) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pauze", Modifier.size(38.dp)) }
            IconButton({ p?.seekToNext() }) { Icon(Icons.Default.SkipNext, "Volgende", Modifier.size(36.dp)) }
            IconButton({ p?.repeatMode = when (rep) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }) {
                Icon(if (rep == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, "Herhalen", tint = if (rep != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else Color.Gray)
            }
        }
    }
}

@Composable
fun EqDialog(onClose: () -> Unit) {
    val eq = PlayerService.eq
    AlertDialog(onClose, confirmButton = { TextButton(onClose) { Text("Klaar") } }, title = { Text("Equalizer") }, text = {
        if (eq == null) Text("Start eerst een nummer om de equalizer te gebruiken.")
        else {
            var on by remember { mutableStateOf(eq.enabled) }
            val range = eq.bandLevelRange
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Aan", Modifier.weight(1f)); Switch(on, { on = it; eq.enabled = it }) }
                for (b in 0 until eq.numberOfBands) {
                    var lvl by remember { mutableStateOf(eq.getBandLevel(b.toShort()).toFloat()) }
                    Text("${eq.getCenterFreq(b.toShort()) / 1000} Hz", style = MaterialTheme.typography.bodySmall)
                    Slider(lvl, { lvl = it; eq.setBandLevel(b.toShort(), it.toInt().toShort()) }, valueRange = range[0].toFloat()..range[1].toFloat())
                }
            }
        }
    })
}
