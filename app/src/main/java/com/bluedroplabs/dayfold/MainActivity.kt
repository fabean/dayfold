package com.bluedroplabs.dayfold

import android.app.Application
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.*
import java.io.File
import java.text.DateFormat
import java.util.Date

private val Paper = Color(0xfffaf7f1)
private val Ink = Color(0xff292539)
private val Muted = Color(0xff6c6670)
private val Plum = Color(0xff674066)
private val Tint = Color(0xffeee5ec)
private val Border = Color(0xffded7d4)
private val Corners = RoundedCornerShape(18.dp)
private val full = Modifier.fillMaxWidth()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Plum, onPrimary = Color.White, background = Paper, onBackground = Ink,
                surface = Paper, onSurface = Ink, outline = Border, onSurfaceVariant = Muted,
                surfaceContainerHigh = Paper, primaryContainer = Tint
            )) { Surface(Modifier.fillMaxSize()) { Dayfold() } }
        }
    }
}

class DayfoldModel(app: Application) : AndroidViewModel(app), SharedPreferences.OnSharedPreferenceChangeListener {
    val library = Library(app)
    var state by mutableStateOf(library.read())
    var albums by mutableStateOf<List<Album>?>(null)
    var picking by mutableStateOf(state.album.isEmpty())
    var message by mutableStateOf("")
    var busy by mutableStateOf("")
    private var task: Job? = null

    init {
        library.prefs.registerOnSharedPreferenceChangeListener(this)
        if (state.server.isNotEmpty() && picking) loadAlbums()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        state = library.read()
    }

    override fun onCleared() {
        library.prefs.unregisterOnSharedPreferenceChangeListener(this)
    }

    private fun runTask(title: String, block: suspend () -> Unit) {
        if (busy.isNotEmpty()) return
        message = ""
        busy = title
        task = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = describe(e)
            } finally {
                state = library.read()
                busy = ""
            }
        }
    }

    fun connect(url: String, email: String, secret: String, key: Boolean, http: Boolean) = runTask("Connecting to Immich") {
        albums = withContext(Dispatchers.IO) {
            library.connect(serverUrl(url, http), email, secret, key)
        }
        picking = true
    }

    fun loadAlbums() = runTask("Loading albums") {
        picking = true
        albums = withContext(Dispatchers.IO) { library.albums() }
    }

    fun sync(id: String? = null) = runTask("Checking album") {
        withContext(Dispatchers.IO) { library.sync(id) { busy = it } }
        picking = false
    }

    fun cancel() { task?.cancel() }

    fun logout() = runTask("Signing out") {
        withContext(Dispatchers.IO) { library.disconnect() }
        albums = null
        picking = true
    }
}

@Composable
private fun Dayfold(vm: DayfoldModel = viewModel()) {
    val state = vm.state
    var logout by remember { mutableStateOf(false) }
    val back = vm.picking && state.album.isNotEmpty()
    val goBack = { vm.picking = false; vm.message = "" }
    BackHandler(back && vm.busy.isEmpty(), onBack = goBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 540.dp).fillMaxHeight()) {
            Row(full.height(66.dp), verticalAlignment = Alignment.CenterVertically) {
                if (back) IconButton(onClick = goBack, enabled = vm.busy.isEmpty()) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Back")
                } else Image(painterResource(R.drawable.ic_dayfold), null,
                    Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(10.dp))
                Text("Dayfold", fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = (-0.8).sp)
                Spacer(Modifier.weight(1f))
                if (state.server.isNotEmpty()) TextButton(onClick = { logout = true }, enabled = vm.busy.isEmpty()) {
                    Text("Sign out")
                }
            }
            if (vm.message.isNotBlank()) {
                Text(vm.message, color = MaterialTheme.colorScheme.error, fontSize = 14.sp,
                    modifier = full.padding(bottom = 10.dp))
            }
            if (vm.busy.isNotEmpty()) {
                Row(full.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(vm.busy, Modifier.weight(1f))
                    if (vm.busy.startsWith("Saving")) TextButton(onClick = vm::cancel) { Text("Cancel") }
                }
            }
            when {
                state.server.isEmpty() -> SignIn(vm)
                vm.picking -> Albums(vm)
                else -> Dashboard(vm, state)
            }
        }
    }
    if (logout) AlertDialog(
        onDismissRequest = { logout = false }, title = { Text("Sign out of Immich?") },
        text = { Text("This removes the downloaded photos and stops rotation. An active Dayfold wallpaper will turn solid until you choose another album.") },
        confirmButton = { TextButton(onClick = { logout = false; vm.logout() }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { logout = false }) { Text("Cancel") } }
    )
}

@Composable
private fun Heading(text: String) {
    Text(text, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp, lineHeight = 35.sp)
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, fontSize = 14.sp, lineHeight = 20.sp, color = Muted)
}

@Composable
private fun Action(label: String, enabled: Boolean = true, click: () -> Unit) {
    Button(onClick = click, modifier = full.heightIn(min = 54.dp), enabled = enabled, shape = Corners) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType, change: (String) -> Unit) {
    OutlinedTextField(value, change, label = { Text(label) }, modifier = full, singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White),
        shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions(keyboardType = type),
        visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
private fun SignIn(vm: DayfoldModel) {
    var server by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var key by remember { mutableStateOf(false) }
    var http by remember(server) { mutableStateOf(false) }
    val insecure = server.trim().startsWith("http://", true)
    Column(full.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Landscape(full.aspectRatio(2.1f).clip(RoundedCornerShape(24.dp)))
        Spacer(Modifier.height(23.dp))
        Heading("Connect to Immich")
        Spacer(Modifier.height(6.dp))
        Note("Choose an album to rotate on your wallpaper, even when you’re offline.")
        Spacer(Modifier.height(20.dp))
        Row(full.background(Color(0xffece7e4), CircleShape).padding(4.dp)) {
            listOf("Email", "API key").forEachIndexed { i, title ->
                val selected = key == (i == 1)
                Box(Modifier.weight(1f).height(40.dp).clip(CircleShape)
                    .background(if (selected) Color.White else Color.Transparent)
                    .clickable(role = Role.Tab) {
                        if (!selected) { key = !key; secret = ""; vm.message = "" }
                    }, contentAlignment = Alignment.Center) {
                    Text(title, color = if (selected) Plum else Muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Field("Server URL", server, KeyboardType.Uri) { server = it }
        if (insecure) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(http, { http = it })
            Note("Allow unencrypted HTTP on my trusted local network. Credentials and photos will be exposed in transit.")
        }
        if (!key) {
            Spacer(Modifier.height(8.dp))
            Field("Email address", email, KeyboardType.Email) { email = it }
        }
        Spacer(Modifier.height(8.dp))
        Field(if (key) "API key" else "Password", secret, KeyboardType.Password) { secret = it }
        if (key) Note("Grant album.read, asset.read and asset.view in Immich.", Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(22.dp))
        Action("Connect to Immich", vm.busy.isEmpty() && server.isNotBlank() && (key || email.isNotBlank()) &&
            secret.isNotBlank() && (!insecure || http)) { vm.connect(server, email, secret, key, http) }
    }
}

@Composable
private fun Albums(vm: DayfoldModel) {
    var query by remember { mutableStateOf("") }
    val albums = vm.albums.orEmpty()
    val enabled = vm.busy.isEmpty()
    Row(full, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Heading("Choose an album") }
        IconButton(onClick = vm::loadAlbums, enabled = enabled) { Icon(Icons.Outlined.Refresh, "Refresh albums") }
    }
    Note("Dayfold saves a local copy of each photo for offline rotation. Videos are skipped.",
        Modifier.padding(top = 6.dp, bottom = 16.dp))
    if (albums.size > 6) {
        Field("Search albums", query, KeyboardType.Text) { query = it }
        Spacer(Modifier.height(14.dp))
    }
    if (albums.isEmpty() && enabled && vm.message.isBlank()) Note("Create an album in Immich, then refresh this list.")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(albums.filter { it.name.contains(query, ignoreCase = true) }, key = { it.id }) { album ->
            Row(full.clip(Corners).background(Color.White).clickable(enabled = enabled) { vm.sync(album.id) }
                .padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                val thumb = Modifier.size(58.dp).clip(RoundedCornerShape(12.dp))
                val cover by produceState<ImageBitmap?>(null, album.cover) {
                    value = withContext(Dispatchers.IO) {
                        album.cover?.let { runCatching { vm.library.cover(it)?.asImageBitmap() }.getOrNull() }
                    }
                }
                cover?.let { Image(it, null, thumb, contentScale = ContentScale.Crop) }
                    ?: Landscape(thumb)
                Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
                    Text(album.name, fontWeight = FontWeight.SemiBold)
                    Note(if (album.count == 1) "1 item" else "${album.count} items")
                }
                Icon(if (album.id == vm.state.album) Icons.Outlined.Check else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    null, tint = Plum)
            }
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(full.heightIn(min = 58.dp).clickable(role = Role.Switch) { change(!checked) }
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Switch(checked, onCheckedChange = change)
    }
}

@Composable
private fun Dashboard(vm: DayfoldModel, s: LibraryState) {
    val context = LocalContext.current
    val component = ComponentName(context, DayfoldWallpaper::class.java)
    var active by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        active = WallpaperManager.getInstance(context).wallpaperInfo?.component == component
        onPauseOrDispose { }
    }
    val photo by produceState<ImageBitmap?>(null, s.current) {
        value = withContext(Dispatchers.IO) {
            s.current?.let { decodePhoto(File(vm.library.folder, it), 720, 680)?.asImageBitmap() }
        }
    }
    var interval by remember { mutableStateOf(false) }
    val enabled = vm.busy.isEmpty()
    val available = s.current != null
    val library = vm.library
    Column(full.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Box(full.height(244.dp).clip(RoundedCornerShape(24.dp)).background(Ink)) {
            photo?.let { Image(it, "Wallpaper preview", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0.25f to Color.Transparent, 1f to Color(0xe6151324))))
            Row(Modifier.align(Alignment.BottomStart).padding(20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.name, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, color = Color.White)
                    Text(if (available) "Photo ${s.index + 1} of ${s.files.size}" else "No photos in this album",
                        color = Color.White, fontSize = 14.sp)
                }
                if (s.files.size > 1) FilledTonalButton(
                    onClick = { library.advance() },
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color.White, contentColor = Ink),
                    contentPadding = PaddingValues(start = 16.dp, end = 8.dp)
                ) {
                    Text("Next")
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
                }
            }
        }
        Row(full, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = vm::loadAlbums, enabled = enabled) { Text("Change album") }
            TextButton(onClick = { vm.sync() }, enabled = enabled) {
                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sync now")
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Rotation", fontWeight = FontWeight.Bold, fontSize = 21.sp)
        Spacer(Modifier.height(12.dp))
        Column(full.clip(Corners).background(Color.White)) {
            Toggle("On every unlock", s.unlock) { library.settings(it, s.timer, s.minutes, s.shuffle) }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Paper, thickness = 2.dp)
            Toggle("On a timer", s.timer) { library.settings(s.unlock, it, s.minutes, s.shuffle) }
            if (s.timer) {
                Row(full.clickable { interval = true }.padding(start = 16.dp, end = 16.dp, bottom = 14.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.minutes == 1) "Every minute" else "Every ${s.minutes} minutes",
                        Modifier.weight(1f), color = Plum, fontWeight = FontWeight.SemiBold)
                    Icon(Icons.Outlined.Edit, "Edit interval", Modifier.size(20.dp), tint = Plum)
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Paper, thickness = 2.dp)
            Toggle("Shuffle photos", s.shuffle) { library.settings(s.unlock, s.timer, s.minutes, it) }
        }
        Spacer(Modifier.height(18.dp))
        Action(if (active) "Wallpaper active · Preview" else "Set live wallpaper", available) {
            val direct = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
            runCatching { context.startActivity(direct) }.onFailure {
                runCatching { context.startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }
                    .onFailure { vm.message = "Open wallpaper settings and select Dayfold." }
            }
        }
        if (s.syncError.isNotEmpty()) Text(s.syncError, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 12.dp))
        val synced = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(s.synced))
        Note("Last sync · $synced\nChecks for changes every 6 hours on unmetered networks.", Modifier.padding(top = 16.dp))
    }
    if (interval) {
        var input by remember { mutableStateOf(s.minutes.toString()) }
        val minutes = input.toIntOrNull() ?: 0
        AlertDialog(onDismissRequest = { interval = false }, title = { Text("Change wallpaper every") },
            text = {
                Column {
                    Field("Minutes", input, KeyboardType.Number) { input = it.filter(Char::isDigit).take(5) }
                    Note("Choose 1 to 10,080 minutes.", Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = minutes in 1..10080, onClick = {
                    library.settings(s.unlock, true, minutes, s.shuffle)
                    interval = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { interval = false }) { Text("Cancel") } })
    }
}
