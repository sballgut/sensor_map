package kr.ac.campusroute.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * The team server the user has set up on this phone: an address with an app token stored for it. The shared-route
 * screen's setting comes first, then the collection screen's. The token is only looked for; the map bundle is
 * fetched without one, and it is never copied anywhere.
 */
fun configuredTeamServer(routeUrl: String?, routeTokenStored: (String) -> Boolean, collectionUrl: String?, collectionToken: String?): String? {
    val route=routeUrl?.trim().orEmpty()
    if(route.isNotEmpty() && routeTokenStored(route)) return route
    val collection=collectionUrl?.trim().orEmpty()
    return collection.takeIf { it.isNotEmpty() && !collectionToken.isNullOrBlank() }
}

/**
 * RF-26: once per app start, looks for a newer map bundle on the team server and installs it with the installer the
 * "지도 업데이트" button uses. Runs off the main thread and never delays the map. Nothing happens without a stored
 * server, without the local-network permission, or when the server cannot be reached. While guidance is active
 * nothing is installed (RF-29); the check is kept and runs again when [trigger] is called after guidance ends.
 */
class StartupMapUpdate(
    private val server: () -> String?,
    private val permitted: () -> Boolean,
    private val currentVersion: () -> String?,
    /** Version the server publishes now; throws when it cannot be read in a short time. */
    private val availableVersion: (String) -> String,
    /** Downloads, verifies and activates; throws and leaves the old version when anything fails (RF-27, RF-28). */
    private val install: (String) -> String,
    private val guidanceActive: () -> Boolean,
    private val executor: Executor = Executors.newSingleThreadExecutor { Thread(it,"map-update").apply { isDaemon=true } }
) {
    enum class Outcome { NOT_CONFIGURED, NOT_PERMITTED, UNREACHABLE, UP_TO_DATE, WAITING_FOR_GUIDANCE, INSTALLED, FAILED }
    private val mutable=MutableStateFlow<String?>(null)
    /** The version this check installed, for the screen to switch to; null when nothing was installed. */
    val installed: StateFlow<String?> = mutable
    @Volatile var last: Outcome?=null
        private set
    private var finished=false
    private var running=false

    /** Call when the app starts and again whenever guidance ends. Does nothing once the check has finished. */
    fun trigger() {
        synchronized(this) { if(finished || running) return; running=true }
        executor.execute {
            var outcome=attempt()
            // Guidance may have ended while this attempt was being refused; nobody would call again for it.
            var repeats=0
            while(outcome==Outcome.WAITING_FOR_GUIDANCE && !guidanceActive() && repeats++<2) outcome=attempt()
            synchronized(this) { last=outcome; running=false; finished=outcome!=Outcome.WAITING_FOR_GUIDANCE }
        }
    }
    private fun attempt(): Outcome = try {
        when {
            guidanceActive() -> Outcome.WAITING_FOR_GUIDANCE
            else -> {
                val base=server()
                if(base==null) Outcome.NOT_CONFIGURED
                else if(!permitted()) Outcome.NOT_PERMITTED
                else check(base)
            }
        }
    } catch(_: Exception) { Outcome.FAILED }
    private fun check(base: String): Outcome {
        val latest=try { availableVersion(base) } catch(_: Exception) { return Outcome.UNREACHABLE }
        if(latest==currentVersion()) return Outcome.UP_TO_DATE
        if(guidanceActive()) return Outcome.WAITING_FOR_GUIDANCE
        return try { mutable.value=install(base); Outcome.INSTALLED }
            catch(_: Exception) { if(guidanceActive()) Outcome.WAITING_FOR_GUIDANCE else Outcome.FAILED }
    }
}
