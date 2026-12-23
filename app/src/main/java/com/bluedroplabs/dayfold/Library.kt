package com.bluedroplabs.dayfold

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.graphics.BitmapFactory
import androidx.core.content.edit
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.random.Random
import java.time.LocalTime

private object Credentials {
    private const val alias = "dayfold.session"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(alias, null) as SecretKey? ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun seal(server: String, secret: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(server.toByteArray())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(secret.toByteArray()), Base64.NO_WRAP)
    }

    fun open(server: String, saved: String): String {
        val bytes = Base64.decode(saved, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(server.toByteArray())
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }
}

data class LibraryState(
    val server: String, val selection: Selection, val name: String, val files: List<String>,
    val allFiles: List<String>, val index: Int, val changed: Long,
    val unlock: Boolean, val timer: Boolean, val minutes: Int, val shuffle: Boolean,
    val doubleTap: Boolean, val orientation: Orientation, val excluded: Set<String>,
    val hours: Hours, val isNight: Boolean, val synced: Long, val syncError: String
) {
    val current get() = files.getOrNull(index)
    val period get() = minutes * 60_000L
}

fun nextIndex(current: Int, count: Int, shuffle: Boolean, steps: Long = 1): Int {
    if (count < 2) return 0
    val delta = if (shuffle) Random.nextInt(1, count) else (steps % count).toInt()
    return (current + delta) % count
}

fun describe(error: Throwable): String = when (error) {
    is Problem -> error.message!!
    is javax.net.ssl.SSLException -> "Check the server’s HTTPS certificate and address."
    is IOException -> "Couldn’t sync. Check the server connection and available storage."
    is org.json.JSONException -> "Unexpected response. Check that the address points to Immich."
    is java.security.GeneralSecurityException -> "Couldn’t read your session. Sign out and reconnect."
    else -> "Couldn’t complete this action. Please try again."
}

private const val JOB = 108
private val syncLock = Mutex()
private val rotationLock = Any()

class Library(context: Context) {
    private val app = context.applicationContext
    val prefs = app.getSharedPreferences("dayfold", Context.MODE_PRIVATE)
    val folder = File(app.noBackupFilesDir, "wallpapers")
    private val jobs = app.getSystemService(JobScheduler::class.java)

    private fun list(key: String) = prefs.getString(key, "")!!.split(',').filter { it.isNotEmpty() }
    private fun set(key: String) = prefs.getStringSet(key, emptySet())!!

    fun read() = synchronized(rotationLock) {
        // Version 1 already used "album" and "files" for the single daytime album.
        val selection = Selection(list("album"), list("nightAlbum"))
        val hours = Hours(prefs.getInt("dayStart", 420), prefs.getInt("nightStart", 1200))
        val night = selection.scheduled && hours.isNight(LocalTime.now())
        val dayFiles = list("files")
        val nightFiles = list("nightFiles")
        val active = if (night) nightFiles else dayFiles
        val orientation = Orientation.valueOf(prefs.getString("orientation", "ALL")!!)
        val excluded = set("excluded")
        val files = eligible(active, excluded, orientation, set("portraits"), set("landscapes"))
        val current = prefs.getString("current", null) ?: dayFiles.getOrNull(prefs.getInt("index", 0))
        LibraryState(
            prefs.getString("server", "")!!, selection,
            prefs.getString(if (night) "nightName" else "name", "")!!, files,
            (dayFiles + nightFiles).distinct(), files.indexOf(current).coerceAtLeast(0),
            prefs.getLong("changed", 0), prefs.getBoolean("unlock", true),
            prefs.getBoolean("timer", false), prefs.getInt("minutes", 30),
            prefs.getBoolean("shuffle", false), prefs.getBoolean("doubleTap", true),
            orientation, excluded, hours, night, prefs.getLong("synced", 0),
            prefs.getString("syncError", "")!!
        )
    }

    fun doubleTap(enabled: Boolean) = prefs.edit { putBoolean("doubleTap", enabled) }

    fun hours(hours: Hours) = prefs.edit {
        putInt("dayStart", hours.day)
        putInt("nightStart", hours.night)
    }

    fun exclude(file: String, exclude: Boolean) = synchronized(rotationLock) {
        val id = file.assetId()
        val excluded = set("excluded")
        prefs.edit { putStringSet("excluded", if (exclude) excluded + id else excluded - id) }
    }

    private fun classify(files: List<String>): Pair<Set<String>, Set<String>> {
        val portraits = mutableSetOf<String>()
        val landscapes = mutableSetOf<String>()
        val known = set("classified")
        val tall = set("portraits")
        val wide = set("landscapes")
        for (file in files) {
            if (file in known) {
                if (file in tall) portraits.add(file)
                if (file in wide) landscapes.add(file)
                continue
            }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(File(folder, file).path, options)
            if (options.outHeight > options.outWidth) portraits.add(file)
            if (options.outWidth > options.outHeight) landscapes.add(file)
        }
        return portraits to landscapes
    }

    suspend fun orientation(value: Orientation) = syncLock.withLock {
        val files = read().allFiles
        val (tall, wide) = classify(files)
        prefs.edit {
            putStringSet("classified", files.toSet())
            putStringSet("portraits", tall)
            putStringSet("landscapes", wide)
            putString("orientation", value.name)
        }
    }

    fun settings(unlock: Boolean, timer: Boolean, minutes: Int, shuffle: Boolean) {
        require(minutes in 1..10080)
        val old = read()
        prefs.edit {
            putBoolean("unlock", unlock)
            putBoolean("timer", timer)
            putInt("minutes", minutes)
            putBoolean("shuffle", shuffle)
            if (timer != old.timer || minutes != old.minutes) putLong("changed", System.currentTimeMillis())
        }
    }

    fun advance(timed: Boolean = false) = synchronized(rotationLock) {
        val s = read()
        val now = System.currentTimeMillis()
        if (s.files.size < 2 || timed && !s.timer) return@synchronized
        if (timed && now < s.changed) {
            prefs.edit { putLong("changed", now) }
            return@synchronized
        }
        val steps = if (timed) (now - s.changed) / s.period else 1L
        if (steps < 1) return@synchronized
        prefs.edit {
            putString("current", s.files[nextIndex(s.index, s.files.size, s.shuffle, steps)])
            putLong("changed", if (timed) s.changed + steps * s.period else now)
        }
    }

    private fun client(): Immich {
        val server = prefs.getString("server", "")!!
        return Immich(server, Credentials.open(server, prefs.getString("secret", "")!!),
            prefs.getBoolean("key", false))
    }

    suspend fun connect(server: String, email: String, password: String, key: Boolean) = syncLock.withLock {
        val token = if (key) password.trim() else Immich.login(server, email, password)
        val api = Immich(server, token, key)
        try {
            val albums = api.albums()
            prefs.edit(commit = true) {
                putString("server", server)
                putString("secret", Credentials.seal(server, token))
                putBoolean("key", key)
            }
            albums
        } catch (e: Exception) {
            runCatching { api.logout() }
            throw e
        }
    }

    fun albums() = client().albums()

    fun cover(id: String) = client().thumbnail(id)?.let {
        BitmapFactory.decodeByteArray(it, 0, it.size)
    }

    suspend fun disconnect() = syncLock.withLock {
        val api = runCatching { client() }.getOrNull()
        jobs.cancel(JOB)
        synchronized(rotationLock) {
            // On Android 9 and 10 clear() alone does not notify wallpaper listeners.
            prefs.edit(commit = true) { clear(); putString("files", "") }
        }
        folder.deleteRecursively()
        runCatching { withTimeoutOrNull(4000) { runInterruptible { api?.logout() } } }
        Unit
    }

    private fun schedule() {
        val job = JobInfo.Builder(JOB, ComponentName(app, AlbumJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setPersisted(true).setPeriodic(6 * 60 * 60 * 1000L).build()
        jobs.schedule(job)
    }

    suspend fun sync(selected: Selection? = null, progress: (String) -> Unit = {}) = syncLock.withLock {
        val initial = read()
        val selection = selected ?: initial.selection
        if (selection.day.isEmpty()) return@withLock
        val api = client()
        val albums = selection.ids.associateWith { id ->
            currentCoroutineContext().ensureActive()
            api.photos(id)
        }
        val (day, night) = selection.merge(albums.mapValues { it.value.second }) { it.id }
        if (selected != null && (day.isEmpty() || (selection.scheduled && night.isEmpty()))) {
            throw Problem("Each rotation needs at least one available photo.")
        }
        val photos = (day + night).distinctBy { it.id }
        fun title(ids: List<String>) = when (ids.size) {
            0 -> ""
            1 -> albums.getValue(ids.single()).first
            else -> "${ids.size} albums"
        }
        folder.mkdirs()
        val files = linkedMapOf<String, String>()
        val partial = File(folder, ".incoming")
        try {
            photos.forEachIndexed { i, photo ->
                currentCoroutineContext().ensureActive()
                progress("Saving photo ${i + 1} of ${photos.size}")
                val stamp = MessageDigest.getInstance("SHA-256").digest(photo.version.toByteArray())
                    .take(8).joinToString("") { "%02x".format(it) }
                val file = File(folder, "${photo.id}-$stamp")
                if (!file.exists()) {
                    api.download(photo.id, partial)
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(partial.path, options)
                    if (options.outWidth <= 0 || options.outHeight <= 0) throw Problem("Immich returned an unreadable photo. Try again.")
                    if (!partial.renameTo(file)) throw IOException("Could not save photo")
                }
                files[photo.id] = file.name
            }
            val (tall, wide) = classify(files.values.toList())
            currentCoroutineContext().ensureActive()
            // Publish both groups together only after every preview is available.
            synchronized(rotationLock) {
                val old = read()
                val keep = files[old.current?.assetId()]
                val now = System.currentTimeMillis()
                val ok = prefs.edit()
                    .putString("album", selection.day.joinToString(","))
                    .putString("nightAlbum", selection.night.joinToString(","))
                    .putString("name", title(selection.day)).putString("nightName", title(selection.night))
                    .putString("files", day.joinToString(",") { files.getValue(it.id) })
                    .putString("nightFiles", night.joinToString(",") { files.getValue(it.id) })
                    .putStringSet("portraits", tall).putStringSet("landscapes", wide)
                    .putStringSet("classified", files.values.toSet())
                    .putString("current", keep).remove("index")
                    .putLong("changed", if (keep != null) old.changed else now)
                    .putLong("synced", now).remove("syncError").commit()
                if (!ok) throw IOException("Could not save albums")
            }
            if (selected != null) schedule()
        } finally {
            val live = read().allFiles.toSet()
            folder.listFiles()?.forEach { if (it.name !in live) it.delete() }
        }
    }
}

class AlbumJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val library = Library(this)
        work = CoroutineScope(Dispatchers.IO).launch {
            try {
                library.sync()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                library.prefs.edit { putString("syncError", describe(e)) }
            }
            withContext(Dispatchers.Main) { jobFinished(params, false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
