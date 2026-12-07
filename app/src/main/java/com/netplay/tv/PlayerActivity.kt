package com.netplay.tv

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.*
import android.util.Rational
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

class PlayerActivity : ComponentActivity() {
    enum class Ov { None, Bar, Settings, Tracks, Eq }

    private lateinit var player: ExoPlayer
    private var enhancer: LoudnessEnhancer? = null
    private var eq: Equalizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var wasPlaying = true
    private var inPip = false

    private var ov by mutableStateOf(Ov.None)
    private var tracks by mutableStateOf(Tracks.EMPTY)
    private var playing by mutableStateOf(true)
    private var title by mutableStateOf("")
    private var boost by mutableIntStateOf(100)
    private var speed by mutableFloatStateOf(1f)
    private var resize by mutableIntStateOf(0)
    private var pipOn by mutableStateOf(true)
    private var screenOff by mutableStateOf(false)
    private var repeatOne by mutableStateOf(false)
    private var sleepMin by mutableIntStateOf(0)
    private var toast by mutableStateOf("")
    private var pos by mutableLongStateOf(0L)
    private var dur by mutableLongStateOf(0L)
    private val eqLevels = mutableStateListOf<Int>()
    private var eqMin = -1500
    private var eqMax = 1500
    private var eqFreqs = listOf<Int>()
    private var uris = listOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pipOn = Repo.getBool(this, "pip", true)
        screenOff = Repo.getBool(this, "screenoff", false)
        player = ExoPlayer.Builder(this).setTrackSelector(DefaultTrackSelector(this)).build()
        player.addListener(object : Player.Listener {
            override fun onTracksChanged(t: Tracks) { tracks = t }
            override fun onIsPlayingChanged(p: Boolean) { playing = p }
            override fun onAudioSessionIdChanged(id: Int) = attachFx(id)
            override fun onMediaItemTransition(m: MediaItem?, r: Int) { title = m?.mediaMetadata?.title?.toString() ?: "" }
            override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED) finish() }
        })
        applyWake()
        handleIntent(intent)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (ov) {
                    Ov.None -> finish()
                    Ov.Bar, Ov.Settings -> closeAll()
                    else -> ov = Ov.Settings
                }
            }
        })
        setContent { NetTheme { Screen() } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }

    private fun handleIntent(i: Intent) {
        val list = i.getStringArrayListExtra("uris") ?: arrayListOf(i.data.toString())
        val titles = i.getStringArrayListExtra("titles")
        val idx = i.getIntExtra("index", 0)
        uris = list
        val items = list.mapIndexed { n, u ->
            val t = titles?.getOrNull(n) ?: if (n == idx) i.getStringExtra("title") ?: Uri.parse(u).lastPathSegment ?: "" else ""
            MediaItem.Builder().setUri(u).setMediaMetadata(MediaMetadata.Builder().setTitle(t).build()).build()
        }
        val start = Repo.pos(this, Uri.parse(list[idx])).let { if (it > 5000) it else 0L }
        player.setMediaItems(items, idx, start)
        player.prepare(); player.playWhenReady = true
        title = items[idx].mediaMetadata.title.toString()
        ov = Ov.None
    }

    private fun attachFx(id: Int) {
        if (id == 0) return
        try { enhancer?.release(); eq?.release() } catch (_: Exception) {}
        try {
            enhancer = LoudnessEnhancer(id)
            eq = Equalizer(0, id).apply {
                enabled = true
                eqMin = bandLevelRange[0].toInt(); eqMax = bandLevelRange[1].toInt()
                eqFreqs = (0 until numberOfBands).map { getCenterFreq(it.toShort()) / 1000 }
                val saved = Repo.getStr(this@PlayerActivity, "eq").split(",").mapNotNull { it.toIntOrNull() }
                eqLevels.clear()
                for (b in 0 until numberOfBands) {
                    val l = saved.getOrNull(b) ?: getBandLevel(b.toShort()).toInt()
                    eqLevels.add(l); setBandLevel(b.toShort(), l.toShort())
                }
            }
        } catch (_: Exception) {}
        applyBoost()
    }

    private fun applyBoost() {
        player.volume = min(boost, 100) / 100f
        try {
            enhancer?.setTargetGain(if (boost > 100) (2000 * log10(boost / 100.0)).toInt() else 0)
            enhancer?.enabled = true
        } catch (_: Exception) {}
    }

    private fun setEq(b: Int, v: Int) {
        val l = v.coerceIn(eqMin, eqMax); eqLevels[b] = l
        try { eq?.setBandLevel(b.toShort(), l.toShort()) } catch (_: Exception) {}
        Repo.putStr(this, "eq", eqLevels.joinToString(","))
    }

    private fun applyWake() = player.setWakeMode(if (screenOff) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NONE)

    private fun say(t: String) { toast = t }

    private fun seekBy(ms: Long) {
        player.seekTo((player.currentPosition + ms).coerceIn(0, max(0, player.duration)))
        pos = player.currentPosition
        say((if (ms > 0) "+" else "−") + (kotlin.math.abs(ms) / 1000) + "s")
    }

    private fun openBar() { wasPlaying = player.isPlaying; player.pause(); ov = Ov.Bar }
    private fun openSettings() { wasPlaying = player.isPlaying; ov = Ov.Settings }
    private fun closeAll() { ov = Ov.None; if (wasPlaying) player.play() }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (e.keyCode == KeyEvent.KEYCODE_MENU) {
                when (ov) { Ov.None -> openSettings(); Ov.Settings -> closeAll(); Ov.Bar -> ov = Ov.Settings; else -> ov = Ov.Settings }
                return true
            }
            if (ov == Ov.None) when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { openBar(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { openSettings(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                    { if (player.isPlaying) player.pause() else player.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-10_000L * (1 + e.repeatCount / 4)); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(10_000L * (1 + e.repeatCount / 4)); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { player.seekToNextMediaItem(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { player.seekToPreviousMediaItem(); return true }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) } catch (_: Exception) {}
        } else say("Picture-in-picture is not supported on this device")
    }

    override fun onUserLeaveHint() { if (pipOn && player.isPlaying) enterPip() }
    override fun onPictureInPictureModeChanged(isIn: Boolean, c: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isIn, c); inPip = isIn; if (isIn) ov = Ov.None
    }

    private fun savePos() {
        val u = uris.getOrNull(player.currentMediaItemIndex) ?: return
        Repo.savePos(this, Uri.parse(u), player.currentPosition, player.duration)
    }
    override fun onStop() {
        super.onStop(); savePos()
        if (!screenOff && !inPip) player.pause()
    }
    override fun onDestroy() {
        savePos(); handler.removeCallbacksAndMessages(null)
        try { enhancer?.release(); eq?.release() } catch (_: Exception) {}
        player.release(); super.onDestroy()
    }

    // ---------------- UI ----------------
    private fun fmt(ms: Long): String {
        val s = max(0, ms) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    @Composable
    private fun Screen() {
        LaunchedEffect(toast) { if (toast.isNotEmpty()) { delay(1300); toast = "" } }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(factory = { c ->
                PlayerView(c).apply { useController = false; isFocusable = false; this.player = this@PlayerActivity.player; keepScreenOn = true }
            }, update = {
                it.resizeMode = when (resize) { 1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM; 2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL; else -> AspectRatioFrameLayout.RESIZE_MODE_FIT }
            }, modifier = Modifier.fillMaxSize())
            if (toast.isNotEmpty() && !inPip) Text(toast, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 40.dp).background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(16.dp, 8.dp))
            if (!playing && ov == Ov.None && !inPip) Text("❚❚", color = Color.White, fontSize = 64.sp, modifier = Modifier.align(Alignment.Center))
            when (ov) {
                Ov.Bar -> BarUI()
                Ov.Settings -> SettingsUI()
                Ov.Tracks -> TracksUI()
                Ov.Eq -> EqUI()
                else -> {}
            }
        }
    }

    @Composable
    private fun BarBtn(glyph: String, label: String, req: FocusRequester? = null, onClick: () -> Unit) {
        Column(Modifier.then(if (req != null) Modifier.focusRequester(req) else Modifier).tvFocus(RoundedCornerShape(10.dp), onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(glyph, color = Color.White, fontSize = 30.sp)
            Text(label, color = Color(0xFFCCCCCC), fontSize = 13.sp)
        }
    }

    @Composable
    private fun BarUI() {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { first.requestFocus() }
        LaunchedEffect(ov) { while (ov == Ov.Bar) { pos = player.currentPosition; dur = max(0, player.duration); delay(300) } }
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent, Color(0xE6000000))))) {
            Text(title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(48.dp))
            Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 48.dp, vertical = 28.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).height(26.dp)
                        .onPreviewKeyEvent { k ->
                            if (k.type == KeyEventType.KeyDown) when (k.key) {
                                Key.DirectionLeft -> { seekBy(-10_000); true }
                                Key.DirectionRight -> { seekBy(10_000); true }
                                Key.DirectionUp -> { ov = Ov.Settings; true }
                                else -> false
                            } else false
                        }.tvFocus(RoundedCornerShape(13.dp)) {}, contentAlignment = Alignment.CenterStart) {
                        Box(Modifier.fillMaxWidth().height(6.dp).background(Color(0x66FFFFFF)))
                        Box(Modifier.fillMaxWidth(if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f).height(6.dp).background(NRed))
                    }
                    Text("  " + fmt(dur - pos), color = Color.White, fontSize = 18.sp)
                }
                Text(fmt(pos), color = Color(0xFFCCCCCC), fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    BarBtn(if (playing) "❚❚" else "▶", if (playing) "Pause" else "Play", first) { if (player.isPlaying) player.pause() else player.play() }
                    BarBtn("|◀", "Previous") { player.seekToPreviousMediaItem() }
                    BarBtn("↺10", "Back 10s") { seekBy(-10_000) }
                    BarBtn("10↻", "Forward 10s") { seekBy(10_000) }
                    BarBtn("▶|", "Next") { player.seekToNextMediaItem() }
                    Spacer(Modifier.weight(1f))
                    BarBtn("🗨", "Audio & Subtitles") { ov = Ov.Tracks }
                    BarBtn("${speed}x", "Speed") { speed = speeds[(speeds.indexOf(speed) + 1) % speeds.size]; player.setPlaybackSpeed(speed) }
                    BarBtn("🔊", "Volume $boost%") { boost = if (boost >= 200) 50 else boost + 25; applyBoost(); say("Volume $boost%") }
                    BarBtn("⚙", "Settings") { ov = Ov.Settings }
                }
            }
        }
    }

    @Composable
    private fun SRow(label: String, value: String, req: FocusRequester? = null, onLeft: (() -> Unit)? = null, onRight: (() -> Unit)? = null, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth()
            .then(if (req != null) Modifier.focusRequester(req) else Modifier)
            .onPreviewKeyEvent { k ->
                if (k.type == KeyEventType.KeyDown && k.key == Key.DirectionLeft && onLeft != null) { onLeft(); true }
                else if (k.type == KeyEventType.KeyDown && k.key == Key.DirectionRight && onRight != null) { onRight(); true }
                else false
            }.tvFocus(RoundedCornerShape(8.dp), onClick).background(Color(0x22FFFFFF)).padding(16.dp, 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Color.White, fontSize = 20.sp)
            Text(value, color = Color(0xFFB3B3B3), fontSize = 20.sp)
        }
    }

    @Composable
    private fun SettingsUI() {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { first.requestFocus() }
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val sleeps = listOf(0, 15, 30, 60, 90)
        val ratios = listOf("Fit", "Zoom", "Stretch")
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(480.dp)
                .background(Brush.horizontalGradient(listOf(Color(0x00000000), Color(0xF2000000), Color(0xFF000000))))
                .padding(start = 60.dp, end = 32.dp, top = 28.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Settings", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { SRow("Audio & Subtitles", "›", first) { ov = Ov.Tracks } }
                    item { SRow("Audio boost  (◀ ▶)", "$boost%", null, { boost = max(0, boost - 10); applyBoost() }, { boost = min(200, boost + 10); applyBoost() }) { boost = 100; applyBoost() } }
                    item { SRow("Equalizer", "›") { ov = Ov.Eq } }
                    item { SRow("Playback speed", "${speed}x") { speed = speeds[(speeds.indexOf(speed) + 1) % speeds.size]; player.setPlaybackSpeed(speed) } }
                    item { SRow("Aspect ratio", ratios[resize]) { resize = (resize + 1) % 3 } }
                    item { SRow("Picture-in-picture on Home", if (pipOn) "On" else "Off") { pipOn = !pipOn; Repo.putBool(this@PlayerActivity, "pip", pipOn) } }
                    item { SRow("Enter picture-in-picture now", "›") { ov = Ov.None; enterPip() } }
                    item { SRow("Play when screen is off", if (screenOff) "On" else "Off") { screenOff = !screenOff; Repo.putBool(this@PlayerActivity, "screenoff", screenOff); applyWake() } }
                    item { SRow("Repeat", if (repeatOne) "One" else "Off") { repeatOne = !repeatOne; player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF } }
                    item {
                        SRow("Sleep timer", if (sleepMin == 0) "Off" else "$sleepMin min") {
                            sleepMin = sleeps[(sleeps.indexOf(sleepMin) + 1) % sleeps.size]
                            handler.removeCallbacksAndMessages(null)
                            if (sleepMin > 0) handler.postDelayed({ player.pause(); say("Sleep timer: paused") }, sleepMin * 60_000L)
                        }
                    }
                    item { SRow("Close", "") { closeAll() } }
                }
            }
        }
    }

    private fun trackLabel(f: Format, i: Int): String {
        val lang = f.language?.takeIf { it != "und" }?.let { Locale(it).displayLanguage.replaceFirstChar { c -> c.uppercase() } }
        val base = f.label ?: lang ?: "Track ${i + 1}"
        return if (f.channelCount > 0) "$base  ·  ${if (f.channelCount == 6) "5.1" else if (f.channelCount == 2) "Stereo" else "${f.channelCount}ch"}" else base
    }

    private fun selectTrack(type: Int, g: Tracks.Group?, i: Int) {
        val b = player.trackSelectionParameters.buildUpon()
        if (g == null) b.setTrackTypeDisabled(type, true)
        else b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
        player.trackSelectionParameters = b.build()
    }

    @Composable
    private fun TracksUI() {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { first.requestFocus() }
        val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val textOff = text.none { it.isSelected }
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                Column(Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Audio", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                    if (audio.isEmpty()) Text("No audio tracks", color = Color.Gray, fontSize = 18.sp)
                    var n = 0
                    audio.forEach { g -> for (i in 0 until g.length) {
                        val sel = g.isTrackSelected(i)
                        SRow(trackLabel(g.getTrackFormat(i), n), if (sel) "✓" else "", if (n == 0) first else null) { selectTrack(C.TRACK_TYPE_AUDIO, g, i) }
                        n++
                    } }
                }
                Column(Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Subtitles", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                    SRow("Off", if (textOff) "✓" else "", if (audio.isEmpty()) first else null) { selectTrack(C.TRACK_TYPE_TEXT, null, 0) }
                    var n = 0
                    text.forEach { g -> for (i in 0 until g.length) {
                        SRow(trackLabel(g.getTrackFormat(i), n), if (g.isTrackSelected(i)) "✓" else "") { selectTrack(C.TRACK_TYPE_TEXT, g, i) }
                        n++
                    } }
                }
            }
            Text("Press Back to return", color = Color.Gray, fontSize = 16.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp))
        }
    }

    @Composable
    private fun EqUI() {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Equalizer", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                if (eqFreqs.isEmpty()) Text("Equalizer not available for this audio", color = Color.Gray, fontSize = 20.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    eqFreqs.forEachIndexed { b, f ->
                        val lv = eqLevels.getOrElse(b) { 0 }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("%+d dB".format(lv / 100), color = Color.White, fontSize = 16.sp)
                            Box(Modifier.size(70.dp, 220.dp).then(if (b == 0) Modifier.focusRequester(first) else Modifier)
                                .onPreviewKeyEvent { k ->
                                    if (k.type == KeyEventType.KeyDown) when (k.key) {
                                        Key.DirectionUp -> { setEq(b, lv + 100); true }
                                        Key.DirectionDown -> { setEq(b, lv - 100); true }
                                        else -> false
                                    } else false
                                }.tvFocus(RoundedCornerShape(10.dp)) { setEq(b, 0) }.background(Color(0x22FFFFFF)),
                                contentAlignment = Alignment.BottomCenter) {
                                Box(Modifier.fillMaxWidth().fillMaxHeight(((lv - eqMin).toFloat() / (eqMax - eqMin)).coerceIn(0.02f, 1f)).background(NRed))
                            }
                            Text(if (f >= 1000) "${f / 1000}kHz" else "${f}Hz", color = Color(0xFFB3B3B3), fontSize = 16.sp)
                        }
                    }
                }
                Text("▲ ▼ adjust band · OK resets band · ◀ ▶ switch band · Back to return", color = Color.Gray, fontSize = 16.sp)
            }
        }
    }
}
