package com.example.tetris.game

/**
 * Spielfeld 10 x 22. Die obersten [HIDDEN] Zeilen sind unsichtbare Spawn-Zeilen.
 * Zeile 0 ist oben.
 */
class Board(val width: Int = WIDTH, val height: Int = HEIGHT) {

    companion object {
        const val WIDTH = 10
        const val HEIGHT = 22
        const val HIDDEN = 2
        const val VISIBLE = HEIGHT - HIDDEN
    }

    private val grid = Array(height) { IntArray(width) }

    operator fun get(x: Int, y: Int): Int = grid[y][x]

    operator fun set(x: Int, y: Int, value: Int) {
        if (x in 0 until width && y in 0 until height) grid[y][x] = value
    }

    fun reset() = grid.forEach { it.fill(CellType.EMPTY) }

    /** Frei = innerhalb der Wände, oberhalb des Bodens und leer. Über dem Feld (y<0) gilt als frei. */
    fun isFree(x: Int, y: Int): Boolean =
        x in 0 until width && y < height && (y < 0 || grid[y][x] == CellType.EMPTY)

    fun fits(type: PieceType, rot: Int, px: Int, py: Int): Boolean {
        val c = Tetromino.cells(type, rot)
        for (i in 0 until 4) if (!isFree(px + c[i * 2], py + c[i * 2 + 1])) return false
        return true
    }

    /** Entfernt volle Reihen, lässt den Rest nachrutschen und liefert die gelöschten Zeilenindizes. */
    fun clearFullLines(): IntArray {
        val full = ArrayList<Int>(4)
        for (y in 0 until height) if (grid[y].all { it != CellType.EMPTY }) full.add(y)
        if (full.isEmpty()) return IntArray(0)
        var write = height - 1
        for (y in height - 1 downTo 0) {
            if (y in full) continue
            if (write != y) grid[y].copyInto(grid[write])
            write--
        }
        for (y in write downTo 0) grid[y].fill(CellType.EMPTY)
        return full.toIntArray()
    }

    /**
     * Schiebt [lines] Strafreihen mit Lücke in Spalte [hole] von unten ein.
     * @return true, wenn dabei Blöcke oben aus dem Feld gedrückt wurden (Top-Out).
     */
    fun addGarbage(lines: Int, hole: Int): Boolean {
        val n = lines.coerceIn(0, height)
        if (n == 0) return false
        var overflow = false
        for (y in 0 until n) if (grid[y].any { it != CellType.EMPTY }) overflow = true
        for (y in 0 until height - n) grid[y + n].copyInto(grid[y])
        for (y in height - n until height) {
            for (x in 0 until width) grid[y][x] = if (x == hole) CellType.EMPTY else CellType.GARBAGE
        }
        return overflow
    }

    /** Oberste belegte Zeile einer Spalte bzw. [height], wenn leer. */
    fun topRow(x: Int): Int {
        for (y in 0 until height) if (grid[y][x] != CellType.EMPTY) return y
        return height
    }

    fun isEmpty(): Boolean = grid.all { row -> row.all { it == CellType.EMPTY } }

    /**
     * Bomben-Explosion: sprengt ein (2r+1)x(2r+1)-Feld um (cx,cy) und lässt die
     * darüberliegenden Blöcke der betroffenen Spalten in den Krater nachrutschen.
     * @return Anzahl zerstörter Blöcke.
     */
    fun explode(cx: Int, cy: Int, radius: Int = 1): Int {
        val x0 = (cx - radius).coerceAtLeast(0)
        val x1 = (cx + radius).coerceAtMost(width - 1)
        val y0 = (cy - radius).coerceAtLeast(0)
        val y1 = (cy + radius).coerceAtMost(height - 1)
        val shift = y1 - y0 + 1
        var removed = 0
        for (x in x0..x1) {
            for (y in y0..y1) if (grid[y][x] != CellType.EMPTY) {
                grid[y][x] = CellType.EMPTY
                removed++
            }
            for (y in y1 downTo shift) grid[y][x] = grid[y - shift][x]
            for (y in 0 until minOf(shift, y1 + 1)) grid[y][x] = CellType.EMPTY
        }
        return removed
    }
}
