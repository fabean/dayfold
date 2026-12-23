package com.bluedroplabs.dayfold

import java.time.LocalTime
import java.time.ZonedDateTime

data class Selection(val day: List<String> = emptyList(), val night: List<String> = emptyList()) {
    val ids get() = (day + night).distinct()
    val scheduled get() = night.isNotEmpty()
}

enum class Orientation(val label: String) { ALL("All"), PORTRAIT("Portrait"), LANDSCAPE("Landscape") }

data class Hours(val day: Int = 7 * 60, val night: Int = 20 * 60) {
    init { require(day in 0..1439 && night in 0..1439 && day != night) }

    fun isNight(time: LocalTime): Boolean {
        val minute = time.toSecondOfDay() / 60
        return if (day < night) minute !in day until night else minute in night until day
    }

    // Re-evaluate against local time at least once a minute, including across DST jumps.
    fun untilNextMinute(now: ZonedDateTime = ZonedDateTime.now()): Long =
        60_000L - now.second * 1000 - now.nano / 1_000_000
}

// The last suffix is a preview revision. Immich IDs can themselves contain hyphens.
fun String.assetId() = substringBeforeLast('-')

fun eligible(
    files: List<String>, excluded: Set<String>, orientation: Orientation,
    portraits: Set<String>, landscapes: Set<String>
): List<String> = files.filter { file ->
    file.assetId() !in excluded && when (orientation) {
        Orientation.ALL -> true
        Orientation.PORTRAIT -> file in portraits
        Orientation.LANDSCAPE -> file in landscapes
    }
}

fun <T> Selection.merge(albums: Map<String, List<T>>, key: (T) -> String): Pair<List<T>, List<T>> {
    fun group(ids: List<String>) = ids.flatMap { albums.getValue(it) }.distinctBy(key)
    return group(day) to group(night)
}

const val FADE_MS = 550

// Launchers may deliver both raw touches and COMMAND_TAP for a single interaction.
// Each stream must produce its own pair. Only one pair can advance the wallpaper.
class TapPairs(private val timeout: Int, private val slop: Int) {
    private data class Tap(val time: Long, val x: Float, val y: Float)
    private val previous = arrayOfNulls<Tap>(2)
    private var ignoreUntil = 0L

    fun reset() = previous.fill(null)

    fun accept(command: Boolean, time: Long, x: Float, y: Float): Boolean {
        if (time < ignoreUntil) return false
        val stream = if (command) 1 else 0
        val first = previous[stream]
        if (first != null && time - first.time in 35L..timeout.toLong() &&
            kotlin.math.hypot(x - first.x, y - first.y) <= slop) {
            reset()
            ignoreUntil = time + timeout
            return true
        }
        previous[stream] = Tap(time, x, y)
        return false
    }
}
