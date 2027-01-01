package ua.blackout.cherkasy.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/** Fetches schedules (via [ScheduleFetcher]) and caches the last good result on disk. */
object ScheduleRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow<Snapshot?>(null)
    @Volatile private var loaded = false
    private val refreshing = Mutex()

    /** The web version's data: the same schedule, read from the site by the Worker in worker/. */
    private const val PUBLISHED_URL = "https://blackout-schedule.oleksiypalamarchuck.workers.dev/schedule.json"
    private const val USER_AGENT = "blackout-widget/1.0"

    // Atomic: the process can be killed mid-write, and a torn file would lose the schedule.
    private fun file(context: Context) = AtomicFile(File(context.applicationContext.filesDir, "schedule.json"))

    fun snapshot(context: Context): StateFlow<Snapshot?> {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                state.value = runCatching { json.decodeFromString<Snapshot>(file(context).readFully().decodeToString()) }.getOrNull()
                loaded = true
            }
        }
        return state.asStateFlow()
    }

    /**
     * Fetches from the site, or from the web version's copy when the site can't be reached. If both
     * fail, the last good data stays, with [Snapshot.lastError] set.
     */
    suspend fun refresh(context: Context): Snapshot = withContext(Dispatchers.IO) {
        val before = snapshot(context).value
        refreshing.withLock {
            val previous = state.value
            // Another refresh finished while this one waited: no need to fetch again.
            if (previous != null && previous.fetchedAt != before?.fetchedAt && previous.lastError == null) return@withLock previous
            val next = try {
                ScheduleFetcher.fetch(previous, USER_AGENT)
            } catch (e: CancellationException) {
                throw e // the work was replaced or stopped; that's not a failed fetch
            } catch (e: Exception) {
                val published = try {
                    ScheduleFetcher.fetchPublished(PUBLISHED_URL, USER_AGENT)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                ScheduleFetcher.fallback(previous, published, e.message ?: e.javaClass.simpleName)
            }
            state.value = next
            runCatching { save(context, next) }
            next
        }
    }

    private fun save(context: Context, snapshot: Snapshot) {
        val file = file(context)
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(Snapshot.serializer(), snapshot).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}
