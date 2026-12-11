package com.nuvio.tv.lisyx

/**
 * Whether the top header holds the focus. A page opened from the header (moving over a tab opens it)
 * must leave the focus there, instead of moving it to its first row.
 */
object LisyxHeaderFocus {
    @Volatile
    var focused: Boolean = false
}
