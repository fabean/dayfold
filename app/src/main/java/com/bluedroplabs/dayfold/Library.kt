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
    val server: String = "", val album: String = "", val name: String = "",
    val files: List<String> = emptyList(), val index: Int = 0, val changed: Long = 0,
    val unlock: Boolean = true, val timer: Boolean = false, val minutes: Int = 30,
    val shuffle: Boolean = false, val synced: Long = 0, val syncError: String = ""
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

    fun read() = synchronized(rotationLock) {
        LibraryState(
            prefs.getString("server", "")!!, prefs.getString("album", "")!!,
            prefs.getString("name", "")!!, prefs.getString("files", "")!!.split(',').filter { it.isNotEmpty() },
            prefs.getInt("index", 0), prefs.getLong("changed", 0),
            prefs.getBoolean("unlock", true), prefs.getBoolean("timer", false),
            prefs.getInt("minutes", 30), prefs.getBoolean("shuffle", false),
            prefs.getLong("synced", 0), prefs.getString("syncError", "")!!
        )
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
            putInt("index", nextIndex(s.index, s.files.size, s.shuffle, steps))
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

    suspend fun sync(selected: String? = null, progress: (String) -> Unit = {}) = syncLock.withLock {
        val initial = read()
        val id = selected ?: initial.album.ifEmpty { return@withLock }
        val api = client()
        val (name, photos) = api.photos(id)
        if (photos.isEmpty() && id != initial.album) throw Problem("This album has no available photos. Choose another album.")
        folder.mkdirs()
        val files = ArrayList<String>()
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
                files.add(file.name)
            }
            currentCoroutineContext().ensureActive()
            // Publish only a complete album. A failed refresh leaves the active files in place.
            synchronized(rotationLock) {
                val old = read()
                val keep = if (old.album == id) files.indexOf(old.current) else -1
                val now = System.currentTimeMillis()
                val ok = prefs.edit().putString("album", id).putString("name", name)
                    .putString("files", files.joinToString(",")).putInt("index", keep.coerceAtLeast(0))
                    .putLong("changed", if (keep >= 0) old.changed else now)
                    .putLong("synced", now).remove("syncError").commit()
                if (!ok) throw IOException("Could not save album")
            }
            if (selected != null) schedule()
        } finally {
            val live = read().files.toSet()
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
