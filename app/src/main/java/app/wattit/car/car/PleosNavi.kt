package app.wattit.car.car

import android.content.Context
import ai.pleos.playground.navi.data.DestinationInfo
import ai.pleos.playground.navi.helper.NaviHelper
import ai.pleos.playground.navi.helper.listener.NaviHelperEventListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** What the navigation knows about the current route. */
interface NaviSource {
    /** Distance left to the destination in metres, or null without a route. */
    suspend fun remainDistanceM(): Int?

    fun release()
}

/**
 * Pleos NaviHelper (pleos.car.permission.NAVI_ROUTE). Answers come through one listener, so each query waits
 * for its callback with a short limit and gives null when the navigation does not answer (no route).
 */
class PleosNavi(context: Context) : NaviSource {
    private val navi = NaviHelper(context.applicationContext)
    @Volatile private var destination: CompletableDeferred<DestinationInfo?>? = null

    private val listener = object : NaviHelperEventListener {
        override fun onDestinationInfo(destinationInfo: DestinationInfo) {
            destination?.complete(destinationInfo)
        }
    }

    init {
        runCatching {
            navi.initialize()
            navi.addListener(listener)
        }
    }

    override suspend fun remainDistanceM(): Int? {
        val waiting = CompletableDeferred<DestinationInfo?>()
        destination = waiting
        if (runCatching { navi.getDestinationInfo() }.isFailure) return null
        val info = withTimeoutOrNull(ANSWER_LIMIT_MS) { waiting.await() } ?: return null
        // The source comment calls it the distance "to the waypoint"; whether it is the destination's is not confirmed yet.
        return info.remainDistance.takeIf { it > 0 }
    }

    override fun release() {
        runCatching { navi.removeListener(listener) }
        runCatching { navi.release() }
    }

    private companion object {
        const val ANSWER_LIMIT_MS = 3_000L
    }
}
