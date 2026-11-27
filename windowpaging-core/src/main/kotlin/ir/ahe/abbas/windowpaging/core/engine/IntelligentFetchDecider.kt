package ir.ahe.abbas.windowpaging.core.engine

/**
 * Pure decision policy implementing Principle 3: Intelligent Call Control.
 *
 * Inspects local contiguous availability inside the active [ir.ahe.abbas.windowpaging.core.model.SyncSegment]
 * against server boundary metadata before permitting any network request.
 */
internal object IntelligentFetchDecider {

    sealed interface Decision {
        /** Local SSOT already holds enough items; advance/slide window with zero network calls. */
        data class AdvanceWindowOnly(val localAvailable: Int, val required: Int) : Decision

        /**
         * Local SSOT holds partial data (>0 items, below prefetch buffer) and remote has more:
         * advance window immediately for 0ms local responsiveness AND prefetch next remote page.
         */
        data class AdvanceAndPrefetch(val localAvailable: Int, val required: Int) : Decision

        /**
         * Local SSOT has reached the segment edge (`localAvailable == 0`) while server has more:
         * fetch from remote first before advancing/sliding so the visible list never shrinks on error.
         */
        data object FetchRemoteThenAdvance : Decision

        /** Neither local storage nor remote server has additional items in this direction. */
        data object BoundaryReached : Decision
    }

    fun decide(
        localAvailableBeyondEdge: Int,
        stepSize: Int,
        prefetchDistance: Int,
        segmentHasMoreInDirection: Boolean,
    ): Decision {
        val prefetchThreshold = stepSize + prefetchDistance
        return when {
            localAvailableBeyondEdge >= prefetchThreshold ->
                Decision.AdvanceWindowOnly(localAvailableBeyondEdge, prefetchThreshold)

            localAvailableBeyondEdge > 0 && !segmentHasMoreInDirection ->
                Decision.AdvanceWindowOnly(localAvailableBeyondEdge, stepSize)

            localAvailableBeyondEdge > 0 && segmentHasMoreInDirection ->
                Decision.AdvanceAndPrefetch(localAvailableBeyondEdge, prefetchThreshold)

            segmentHasMoreInDirection ->
                Decision.FetchRemoteThenAdvance

            else ->
                Decision.BoundaryReached
        }
    }
}
