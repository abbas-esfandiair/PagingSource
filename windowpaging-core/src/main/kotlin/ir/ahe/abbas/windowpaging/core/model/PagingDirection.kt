package ir.ahe.abbas.windowpaging.core.model

/**
 * Logical traversal direction within an ordered dataset.
 *
 * - [PREVIOUS]: Toward earlier / lower [OrderedCursor] items (e.g. older chat history).
 * - [NEXT]: Toward later / higher [OrderedCursor] items (e.g. newer messages or feed tail).
 */
enum class PagingDirection {
    PREVIOUS,
    NEXT,
}
