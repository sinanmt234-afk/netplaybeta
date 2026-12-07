package com.netplay.tv

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import coil.request.videoFrameMillis

val NRed = Color(0xFFE50914)
val NBg = Color(0xFF141414)

@Composable
fun NetTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = darkColorScheme(primary = NRed, background = NBg, surface = NBg), content = content)

fun Modifier.tvFocus(shape: Shape = RoundedCornerShape(6.dp), onClick: () -> Unit) = composed {
    var f by remember { mutableStateOf(false) }
    val s by animateFloatAsState(if (f) 1.07f else 1f, label = "s")
    this.onFocusChanged { f = it.isFocused }
        .graphicsLayer { scaleX = s; scaleY = s }
        .then(if (f) Modifier.border(3.dp, Color.White, shape) else Modifier)
        .clip(shape).clickable(onClick = onClick)
}

class MainActivity : ComponentActivity() {
    private var items by mutableStateOf(listOf<Media>())
    private val perm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CastServer.start(applicationContext)
        val p = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        perm.launch(p)
        setContent { NetTheme { App() } }
    }
    override fun onResume() { super.onResume(); refresh() }
    private fun refresh() { items = Repo.load(this) }

    private fun play(list: List<Media>, index: Int) {
        startActivity(Intent(this, PlayerActivity::class.java).setData(list[index].uri)
            .putStringArrayListExtra("uris", ArrayList(list.map { it.uri.toString() }))
            .putStringArrayListExtra("titles", ArrayList(list.map { it.title }))
            .putExtra("index", index))
    }

    @Composable
    fun App() {
        val ctx = LocalContext.current
        val loader = remember { ImageLoader.Builder(ctx).components { add(VideoFrameDecoder.Factory()) }.build() }
        var tab by remember { mutableIntStateOf(1) }
        val tabs = listOf("⌕  Search", "Home", "Videos", "Music", "Cast", "Settings")
        Column(Modifier.fillMaxSize().background(NBg)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("NETPLAY", color = NRed, fontSize = 34.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                Spacer(Modifier.width(40.dp))
                tabs.forEachIndexed { i, t ->
                    Box(Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(20.dp)) { tab = i }
                        .background(if (tab == i) Color(0x33FFFFFF) else Color.Transparent).padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(t, color = if (tab == i) Color.White else Color(0xFFB3B3B3), fontSize = 18.sp,
                            fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            when (tab) {
                0 -> SearchScreen(loader)
                1 -> Home(loader)
                2 -> Grid(items.filter { it.isVideo }, loader)
                3 -> Grid(items.filter { !it.isVideo }, loader)
                4 -> CastScreen()
                else -> SettingsScreen()
            }
        }
    }

    @Composable
    fun Thumb(m: Media, loader: ImageLoader, modifier: Modifier) {
        if (m.isVideo) AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(m.uri).videoFrameMillis(5000).crossfade(true).build(),
            imageLoader = loader, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.background(Color(0xFF222222)))
        else {
            val h = m.title.hashCode()
            val c1 = Color(((h and 0x7F7F7F) or 0xFF000000.toInt()))
            Box(modifier.background(Brush.linearGradient(listOf(c1, Color(0xFF111111)))),
                contentAlignment = Alignment.Center) { Text("♪", fontSize = 56.sp, color = Color.White.copy(alpha = .8f)) }
        }
    }

    @Composable
    fun MCard(m: Media, loader: ImageLoader, w: Dp, onClick: () -> Unit) {
        val ctx = LocalContext.current
        val saved = remember(m.uri) { Repo.pos(ctx, m.uri) }
        Column(Modifier.width(w)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).tvFocus(onClick = onClick)) {
                Thumb(m, loader, Modifier.fillMaxSize())
                if (saved > 0 && m.durationMs > 0)
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x99000000))) {
                        Box(Modifier.fillMaxWidth((saved.toFloat() / m.durationMs).coerceIn(0f, 1f)).fillMaxHeight().background(NRed))
                    }
            }
            Text(m.title, color = Color(0xFFD0D0D0), fontSize = 15.sp, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
        }
    }

    @Composable
    fun MediaRow(title: String, list: List<Media>, loader: ImageLoader) {
        if (list.isEmpty()) return
        Column(Modifier.padding(top = 20.dp)) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 48.dp, bottom = 10.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                itemsIndexed(list) { i, m -> MCard(m, loader, 250.dp) { play(list, i) } }
            }
        }
    }

    @Composable
    fun Home(loader: ImageLoader) {
        val ctx = LocalContext.current
        val videos = items.filter { it.isVideo }
        val cont = remember(items) { items.filter { Repo.pos(ctx, it.uri) > 5000 } }
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No videos or music found.\nAdd files to this device or plug in a USB drive,\nor use Cast to play from your phone.", color = Color.Gray, fontSize = 22.sp)
            }
            return
        }
        val hero = cont.firstOrNull() ?: videos.firstOrNull() ?: items.first()
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Box(Modifier.fillMaxWidth().height(340.dp)) {
                    Thumb(hero, loader, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(NBg, Color.Transparent))))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, NBg))))
                    Column(Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 28.dp).width(560.dp)) {
                        Text(hero.title, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Black, maxLines = 2)
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.tvFocus(RoundedCornerShape(6.dp)) { play(listOf(hero), 0) }.background(Color.White).padding(horizontal = 28.dp, vertical = 10.dp)) {
                                Text("▶  Play", color = Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(Modifier.tvFocus(RoundedCornerShape(6.dp)) { play(items, items.indexOf(hero)) }.background(Color(0x99808080)).padding(horizontal = 28.dp, vertical = 10.dp)) {
                                Text("Play all from here", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            item { MediaRow("Continue Watching", cont, loader) }
            item { MediaRow("Recently Added", items.take(20), loader) }
            item { MediaRow("Movies & Videos", videos, loader) }
            item { MediaRow("Music", items.filter { !it.isVideo }, loader) }
            items(items.groupBy { it.folder }.toList()) { (f, l) -> MediaRow(f, l, loader) }
            item { Spacer(Modifier.height(40.dp)) }
        }
    }

    @Composable
    fun Grid(list: List<Media>, loader: ImageLoader) {
        LazyVerticalGrid(GridCells.Adaptive(240.dp), contentPadding = PaddingValues(48.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            itemsIndexed(list) { i, m -> MCard(m, loader, 240.dp) { play(list, i) } }
        }
    }

    @Composable
    fun SearchScreen(loader: ImageLoader) {
        var q by remember { mutableStateOf("") }
        val fr = remember { FocusRequester() }
        LaunchedEffect(Unit) { fr.requestFocus() }
        val res = if (q.isBlank()) items else items.filter { it.title.contains(q, true) || it.folder.contains(q, true) }
        Column {
            Box(Modifier.padding(horizontal = 48.dp).fillMaxWidth().background(Color(0xFF333333), RoundedCornerShape(8.dp)).padding(16.dp)) {
                if (q.isEmpty()) Text("Search titles, folders, music…", color = Color.Gray, fontSize = 22.sp)
                BasicTextField(q, { q = it }, textStyle = TextStyle(color = Color.White, fontSize = 22.sp),
                    cursorBrush = SolidColor(NRed), singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(fr))
            }
            Text(if (q.isBlank()) "Popular on NetPlay" else "Results for \"$q\"", color = Color.White, fontSize = 20.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 48.dp, top = 16.dp))
            Grid(res, loader)
        }
    }

    @Composable
    fun CastScreen() {
        var url by remember { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 48.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Cast to NetPlay", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black)
            Text("Open the NetPlay phone app on the same Wi-Fi and pick this TV.", color = Color(0xFFB3B3B3), fontSize = 20.sp)
            Text("Manual address:  http://${CastServer.localIp()}:${CastServer.PORT}/cast?url=<video link>", color = NRed, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text("Or play a stream / video link directly:", color = Color.White, fontSize = 20.sp)
            Box(Modifier.fillMaxWidth().background(Color(0xFF333333), RoundedCornerShape(8.dp)).padding(16.dp)) {
                if (url.isEmpty()) Text("https://…/video.mp4  or  .m3u8", color = Color.Gray, fontSize = 20.sp)
                BasicTextField(url, { url = it }, textStyle = TextStyle(color = Color.White, fontSize = 20.sp), cursorBrush = SolidColor(NRed), singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.tvFocus { if (url.isNotBlank()) startActivity(Intent(this@MainActivity, PlayerActivity::class.java).setData(Uri.parse(url.trim())).putExtra("title", "Stream")) }
                .background(Color.White).padding(horizontal = 28.dp, vertical = 10.dp)) { Text("▶  Play link", color = Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        }
    }

    @Composable
    fun SettingsScreen() {
        Column(Modifier.padding(horizontal = 48.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Settings", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black)
            Text("NetPlay 1.0 · Player options are inside the video: press Up or Menu while playing.", color = Color(0xFFB3B3B3), fontSize = 18.sp)
            Box(Modifier.tvFocus {
                try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
            }.background(Color(0x33FFFFFF)).padding(horizontal = 24.dp, vertical = 12.dp)) {
                Text("Allow casting while NetPlay is in background", color = Color.White, fontSize = 20.sp)
            }
        }
    }
}
