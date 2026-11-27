package ir.ahe.abbas.windowpaging.core.model

/**
 * Immutable, validated configuration governing window expansion, sliding limits, prefetching,
 * and centered jump windows.
 */
data class WindowConfig(
    val initialSize: Int = 30,
    val stepSize: Int = 30,
    val maxWindow: Int = 150,
    val prefetchDistance: Int = 10,
    val jumpHalfWindow: Int = 30,
    val displayOrder: DisplayOrder = DisplayOrder.ASCENDING,
    val defaultAnchorMode: AnchorMode = AnchorMode.HEAD,
    val enableSliding: Boolean = true,
) {
    init {
        require(initialSize > 0) { "initialSize must be > 0, was $initialSize" }
        require(stepSize > 0) { "stepSize must be > 0, was $stepSize" }
        require(maxWindow >= initialSize) { "maxWindow ($maxWindow) must be >= initialSize ($initialSize)" }
        require(prefetchDistance >= 0) { "prefetchDistance must be >= 0, was $prefetchDistance" }
        require(jumpHalfWindow > 0) { "jumpHalfWindow must be > 0, was $jumpHalfWindow" }
        require(jumpHalfWindow * 2 + 1 <= maxWindow) {
            "jumpHalfWindow * 2 + 1 (${jumpHalfWindow * 2 + 1}) must fit inside maxWindow ($maxWindow)"
        }
    }
}
