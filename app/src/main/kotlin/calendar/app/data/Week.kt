// Where the events of one day stand among its hours
package calendar.app.data

import java.time.LocalDate

const val DAY_MINUTES = 24 * 60

// Shorter ones are drawn as long as this, or nobody could read or press them
private const val LEAST = 30

// from, to: minutes of the day. column: events at the same time stand beside each other.
class Placed(val one: Occurrence, val from: Int, val to: Int, val column: Int, val columns: Int)

private class Piece(val one: Occurrence, val from: Int, val to: Int) {
    var column = 0
}

// Events of whole days are not in it, they stand above the hours
fun place(events: List<Occurrence>, day: LocalDate): List<Placed> {
    val pieces = events.filterNot { it.isLong }.map { one ->
        val from = if (one.day < day) 0 else one.start.toLocalTime().toSecondOfDay() / 60
        val to = if (one.end.toLocalDate() > day) DAY_MINUTES else one.end.toLocalTime().toSecondOfDay() / 60
        val begin = minOf(from, DAY_MINUTES - LEAST)
        Piece(one, begin, maxOf(to, begin + LEAST))
    }.sortedWith(compareBy<Piece> { it.from }.thenByDescending { it.to })

    val placed = ArrayList<Placed>()
    // Events that touch each other, directly or through others between them
    val group = ArrayList<Piece>()
    val ends = ArrayList<Int>()
    fun close() {
        group.mapTo(placed) { Placed(it.one, it.from, it.to, it.column, ends.size) }
        group.clear()
        ends.clear()
    }
    for (piece in pieces) {
        if (ends.isNotEmpty() && piece.from >= ends.max()) close()
        val free = ends.indexOfFirst { it <= piece.from }
        piece.column = if (free >= 0) free else ends.size
        if (free >= 0) ends[free] = piece.to else ends += piece.to
        group += piece
    }
    close()
    return placed
}
