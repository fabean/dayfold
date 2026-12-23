package com.bluedroplabs.dayfold

import android.app.Application
import android.app.TimePickerDialog
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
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
    var picking by mutableStateOf(state.selection.day.isEmpty())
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

    fun sync(id: Selection? = null) = runTask("Checking albums") {
        withContext(Dispatchers.IO) { library.sync(id) { busy = it } }
        picking = false
    }

    fun filter(value: Orientation) = runTask("Checking photo sizes") {
        withContext(Dispatchers.IO) { library.orientation(value) }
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
    var photos by remember { mutableStateOf(false) }
    LifecycleResumeEffect(state.selection.scheduled) {
        vm.state = vm.library.read()
        val clock = if (state.selection.scheduled) vm.viewModelScope.launch {
            while (isActive) {
                delay(state.hours.untilNextMinute())
                vm.state = vm.library.read()
            }
        } else null
        onPauseOrDispose { clock?.cancel() }
    }
    val back = photos || vm.picking && state.selection.day.isNotEmpty()
    val goBack = { photos = false; vm.picking = false; vm.message = "" }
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
                photos -> Photos(vm, state)
                else -> Dashboard(vm, state) { photos = true }
            }
        }
    }
    if (logout) AlertDialog(
        onDismissRequest = { logout = false }, title = { Text("Sign out of Immich?") },
        text = { Text("This removes the downloaded photos and stops rotation. An active Dayfold wallpaper will turn solid until you choose another album.") },
        confirmButton = { TextButton(onClick = { logout = false; photos = false; vm.logout() }) { Text("Sign out") } },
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
        Note("Rotate photos from your albums on your wallpaper, even when you’re offline.")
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
private fun Choice(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    Row(full.background(Color(0xffece7e4), CircleShape).padding(4.dp)) {
        labels.forEachIndexed { i, label ->
            val checked = i == selected
            Box(Modifier.weight(1f).clip(CircleShape)
                .background(if (checked) Color.White else Color.Transparent)
                .selectable(checked, role = Role.Tab) { select(i) }
                .heightIn(min = 42.dp), contentAlignment = Alignment.Center) {
                Text(label, color = if (checked) Plum else Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ColumnScope.Albums(vm: DayfoldModel) {
    var query by remember { mutableStateOf("") }
    var night by remember { mutableStateOf(false) }
    var dayIds by remember { mutableStateOf(vm.state.selection.day) }
    var nightIds by remember { mutableStateOf(vm.state.selection.night) }
    val albums = vm.albums.orEmpty()
    val enabled = vm.busy.isEmpty()
    val selected = if (night) nightIds else dayIds
    Row(full, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Heading("Choose albums") }
        IconButton(onClick = vm::loadAlbums, enabled = enabled) { Icon(Icons.Outlined.Refresh, "Refresh albums") }
    }
    Note(if (night) "Optional. Pick night albums, or clear them to use the daytime photos around the clock."
        else "Combine albums in one rotation. Shared photos appear once. Videos are skipped.",
        Modifier.padding(top = 6.dp, bottom = 16.dp))
    Choice(listOf("Day · ${dayIds.size}", "Night · ${nightIds.size}"), if (night) 1 else 0) { night = it == 1 }
    if (albums.size > 6) Field("Search albums", query, KeyboardType.Text) { query = it }
    if (albums.isEmpty() && enabled && vm.message.isBlank()) Note("Create an album in Immich, then refresh this list.")
    LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(albums.filter { it.name.contains(query, ignoreCase = true) }, key = { it.id }) { album ->
            val checked = album.id in selected
            Row(full.clip(Corners).background(if (checked) Tint else Color.White)
                .toggleable(checked, enabled, role = Role.Checkbox) { include ->
                    val ids = if (include) selected + album.id else selected - album.id
                    if (night) nightIds = ids else dayIds = ids
                }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                val thumb = Modifier.size(58.dp).clip(RoundedCornerShape(12.dp))
                val cover by produceState<ImageBitmap?>(null, album.cover) {
                    value = withContext(Dispatchers.IO) {
                        album.cover?.let { runCatching { vm.library.cover(it)?.asImageBitmap() }.getOrNull() }
                    }
                }
                cover?.let { Image(it, null, thumb, contentScale = ContentScale.Crop) } ?: Landscape(thumb)
                Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
                    Text(album.name, fontWeight = FontWeight.SemiBold)
                    Note(if (album.count == 1) "1 item" else "${album.count} items")
                }
                Checkbox(checked, onCheckedChange = null)
            }
        }
    }
    val available = albums.map { it.id }.toSet()
    val selection = Selection(dayIds.filter { it in available }, nightIds.filter { it in available })
    if (nightIds.isNotEmpty()) TextButton(onClick = { nightIds = emptyList() }, enabled = enabled) {
        Text("Clear night albums")
    }
    if (selection.day.isEmpty()) Note("Select at least one daytime album.", Modifier.padding(bottom = 8.dp))
    Action("Save albums", enabled && selection.day.isNotEmpty()) { vm.sync(selection) }
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun Photos(vm: DayfoldModel, state: LibraryState) {
    var hiddenOnly by remember { mutableStateOf(false) }
    val hidden = state.allFiles.filter { it.assetId() in state.excluded }
    Heading("Manage photos")
    Note("Tap a photo to exclude it from both rotations. Tap again to restore it. Your Immich albums stay unchanged.",
        Modifier.padding(vertical = 12.dp))
    Choice(listOf("All · ${state.allFiles.size}", "Excluded · ${hidden.size}"), if (hiddenOnly) 1 else 0) {
        hiddenOnly = it == 1
    }
    if (hiddenOnly && hidden.isEmpty()) Note("No photos excluded.", Modifier.padding(top = 16.dp))
    LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        items(if (hiddenOnly) hidden else state.allFiles, key = { it }) { file ->
            val photo by produceState<ImageBitmap?>(null, file) {
                value = withContext(Dispatchers.IO) {
                    decodePhoto(File(vm.library.folder, file), 240, 300)?.asImageBitmap()
                }
            }
            val excluded = file.assetId() in state.excluded
            Box(Modifier.aspectRatio(.78f).clip(RoundedCornerShape(12.dp)).background(Tint)
                .toggleable(!excluded, role = Role.Checkbox) { vm.library.exclude(file, !it) }) {
                photo?.let { Image(it, "Photo ${state.allFiles.indexOf(file) + 1}", Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop) }
                if (excluded) Box(Modifier.fillMaxSize().background(Ink.copy(alpha = .64f)))
                Icon(if (excluded) Icons.Outlined.Close else Icons.Outlined.Check,
                    if (excluded) "Excluded" else "Included",
                    Modifier.align(Alignment.TopEnd).padding(7.dp).background(if (excluded) Ink else Plum, CircleShape)
                        .padding(4.dp).size(15.dp), tint = Color.White)
            }
        }
    }
}

@Composable
private fun Schedule(vm: DayfoldModel, s: LibraryState) {
    val context = LocalContext.current
    val clock24 = android.text.format.DateFormat.is24HourFormat(context)
    val format = DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm a")
    Column(full.clip(Corners).background(Color.White)) {
        listOf(true, false).forEach { day ->
            val minute = if (day) s.hours.day else s.hours.night
            Row(full.clickable {
                TimePickerDialog(context, { _, h, m ->
                    val value = h * 60 + m
                    if (value == (if (day) s.hours.night else s.hours.day)) {
                        vm.message = "Choose different start times for day and night."
                    } else {
                        vm.message = ""
                        vm.library.hours(if (day) s.hours.copy(day = value) else s.hours.copy(night = value))
                    }
                }, minute / 60, minute % 60, clock24).show()
            }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (day) "Day starts" else "Night starts", Modifier.weight(1f))
                Text(LocalTime.ofSecondOfDay(minute * 60L).format(format), color = Plum, fontWeight = FontWeight.SemiBold)
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Plum)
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
private fun Dashboard(vm: DayfoldModel, s: LibraryState, manage: () -> Unit) {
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
            Crossfade(photo, animationSpec = tween(FADE_MS), label = "Photo change") { bitmap ->
                bitmap?.let { Image(it, "Wallpaper preview", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            if (s.selection.scheduled) {
                Text(if (s.isNight) "Night" else "Day", color = Color.White, fontSize = 14.sp,
                    modifier = Modifier.padding(16.dp).background(Ink.copy(alpha = .75f), CircleShape)
                        .padding(horizontal = 14.dp, vertical = 6.dp))
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0.25f to Color.Transparent, 1f to Color(0xe6151324))))
            Row(Modifier.align(Alignment.BottomStart).padding(20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.name, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, color = Color.White)
                    Text(if (available) "Photo ${s.index + 1} of ${s.files.size}" else "No matching photos",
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
            TextButton(onClick = vm::loadAlbums, enabled = enabled) { Text("Albums") }
            TextButton(onClick = manage, enabled = enabled) { Text("Manage photos") }
            TextButton(onClick = { vm.sync() }, enabled = enabled) {
                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sync now")
            }
        }
        Choice(Orientation.entries.map { it.label }, s.orientation.ordinal) {
            if (enabled) vm.filter(Orientation.entries[it])
        }
        if (!available) Note("Try All, restore excluded photos, or select another album.", Modifier.padding(top = 8.dp))
        if (s.selection.scheduled) {
            Spacer(Modifier.height(14.dp))
            Schedule(vm, s)
        }
        Spacer(Modifier.height(18.dp))
        Text("Rotation", fontWeight = FontWeight.Bold, fontSize = 21.sp)
        Spacer(Modifier.height(12.dp))
        Column(full.clip(Corners).background(Color.White)) {
            Toggle("On every unlock", s.unlock) { library.settings(it, s.timer, s.minutes, s.shuffle) }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Paper, thickness = 2.dp)
            Toggle("Double-tap wallpaper", s.doubleTap) { library.doubleTap(it) }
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
        Note("Double-tap an empty area of your home screen, or add the Dayfold Next wallpaper widget.",
            Modifier.padding(top = 14.dp))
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
