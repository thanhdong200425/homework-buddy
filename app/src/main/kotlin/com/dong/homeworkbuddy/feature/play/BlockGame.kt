package com.dong.homeworkbuddy.feature.play

import kotlin.random.Random

/** One square of a shape, measured from the shape's top-left. */
data class Cell(val row: Int, val col: Int)

/** The fixed shapes. There is no rotated copy: each shape has one direction. */
enum class PieceKind {
    MONO,
    DOMINO,
    TROMINO_I,
    TROMINO_L,
    SQUARE,
    T,
    Z,
    I4,
    ;

    fun cells(): List<Cell> = when (this) {
        MONO -> listOf(Cell(0, 0))
        DOMINO -> listOf(Cell(0, 0), Cell(0, 1))
        TROMINO_I -> listOf(Cell(0, 0), Cell(0, 1), Cell(0, 2))
        TROMINO_L -> listOf(Cell(0, 0), Cell(1, 0), Cell(1, 1))
        SQUARE -> listOf(Cell(0, 0), Cell(0, 1), Cell(1, 0), Cell(1, 1))
        T -> listOf(Cell(0, 0), Cell(0, 1), Cell(0, 2), Cell(1, 1))
        Z -> listOf(Cell(0, 0), Cell(0, 1), Cell(1, 1), Cell(1, 2))
        I4 -> listOf(Cell(0, 0), Cell(0, 1), Cell(0, 2), Cell(0, 3))
    }
}

/** Colors of placed blocks. The screen maps these to paint. */
enum class BlockColor { BLUE, AMBER, GREEN, PURPLE, TEAL }

/** One shape waiting to be placed. [id] is unique inside the session. */
data class TrayPiece(val id: Int, val kind: PieceKind, val color: BlockColor)

/** The result of trying to put one shape on the board. [game] is the same object when the tap does not fit. */
data class PlaceOutcome(val game: BlockGame, val linesCleared: Int, val placed: Boolean)

/**
 * An 8×8 board and a tray of shapes. Pure Kotlin: no Android types.
 * - [place] uses the shape's top-left cell as the anchor.
 * - A full row or a full column clears at once. Cells in both are removed once, and both lines count.
 * - When the tray is not empty and no shape in it fits, the board locks and the leftover shapes are dropped.
 *   A later [deal] does nothing, so the rest of the review can continue without the board.
 */
data class BlockGame(
    val grid: List<List<BlockColor?>>,
    val tray: List<TrayPiece>,
    val score: Int,
    val locked: Boolean,
    val queue: List<PieceKind>,
    val seed: Long,
    val nextId: Int,
    val colorIndex: Int,
) {
    val size: Int get() = grid.size

    /** Adds [count] shapes to the tray. Does nothing when the board is locked or [count] is 0. */
    fun deal(count: Int): BlockGame {
        if (locked || count <= 0) return this
        var queue = this.queue
        var nextId = this.nextId
        var colorIndex = this.colorIndex
        var salt = nextId
        val dealt = ArrayList<TrayPiece>(count)
        repeat(count) {
            if (queue.isEmpty()) {
                queue = shuffledKinds(seed xor salt.toLong() * 31L)
                salt += 1
            }
            val kind = queue.first()
            queue = queue.drop(1)
            val color = BlockColor.entries[colorIndex % BlockColor.entries.size]
            dealt += TrayPiece(nextId, kind, color)
            nextId += 1
            colorIndex += 1
        }
        return copy(tray = tray + dealt, queue = queue, nextId = nextId, colorIndex = colorIndex).lockIfStuck()
    }

    /**
     * Puts the shape [pieceId] with its top-left on ([anchorRow], [anchorCol]).
     * An illegal tap (no such shape, off the board, or on a filled cell) returns this same game.
     */
    fun place(pieceId: Int, anchorRow: Int, anchorCol: Int): PlaceOutcome {
        if (locked) return PlaceOutcome(this, linesCleared = 0, placed = false)
        val piece = tray.find { it.id == pieceId } ?: return PlaceOutcome(this, linesCleared = 0, placed = false)
        if (!canPlace(piece, anchorRow, anchorCol)) return PlaceOutcome(this, linesCleared = 0, placed = false)
        val covered = piece.kind.cells().map { Cell(anchorRow + it.row, anchorCol + it.col) }
        val painted = grid.paint(covered, piece.color)
        // Only lines this shape just finished. A line that was already full is not cleared again.
        val fullRows = covered.map { it.row }.toSet().filter { row -> painted[row].all { it != null } }.toSet()
        val fullCols = covered.map { it.col }.toSet().filter { col -> painted.all { it[col] != null } }.toSet()
        val lines = fullRows.size + fullCols.size
        val cleared = if (lines == 0) painted else painted.clearLines(fullRows, fullCols)
        val next = copy(
            grid = cleared,
            tray = tray.filter { it.id != pieceId },
            score = score + PlayRules.points(piece.kind.cells().size, lines),
        ).lockIfStuck()
        return PlaceOutcome(next, linesCleared = lines, placed = true)
    }

    fun canPlace(piece: TrayPiece, anchorRow: Int, anchorCol: Int): Boolean {
        if (grid.isEmpty()) return false
        return piece.kind.cells().all { cell ->
            val row = anchorRow + cell.row
            val col = anchorCol + cell.col
            row in grid.indices && col in grid[row].indices && grid[row][col] == null
        }
    }

    private fun fits(piece: TrayPiece): Boolean {
        for (row in grid.indices) {
            for (col in grid[row].indices) {
                if (canPlace(piece, row, col)) return true
            }
        }
        return false
    }

    /** Drops the tray and locks when every waiting shape is blocked. An empty tray stays playable. */
    private fun lockIfStuck(): BlockGame {
        if (tray.isEmpty() || tray.any(::fits)) return this
        return copy(tray = emptyList(), locked = true)
    }

    companion object {
        fun emptyGrid(size: Int = PlayRules.BOARD_SIZE): List<List<BlockColor?>> = List(size) { List(size) { null } }

        /** A new empty board. The same [seed] always deals the same shapes. */
        fun new(seed: Long): BlockGame = BlockGame(
            grid = emptyGrid(),
            tray = emptyList(),
            score = 0,
            locked = false,
            queue = shuffledKinds(seed),
            seed = seed,
            nextId = 1,
            colorIndex = 0,
        )

        /** Several copies of every shape, shuffled. A review session needs at most 15 shapes. */
        fun shuffledKinds(seed: Long): List<PieceKind> {
            val kinds = PieceKind.entries
            return List(4) { kinds.toList() }.flatten().shuffled(Random(seed))
        }
    }
}

private fun List<List<BlockColor?>>.paint(cells: List<Cell>, color: BlockColor): List<List<BlockColor?>> {
    val marks = cells.toSet()
    return mapIndexed { row, line ->
        line.mapIndexed { col, cell -> if (Cell(row, col) in marks) color else cell }
    }
}

private fun List<List<BlockColor?>>.clearLines(rows: Set<Int>, cols: Set<Int>): List<List<BlockColor?>> =
    mapIndexed { row, line ->
        line.mapIndexed { col, cell -> if (row in rows || col in cols) null else cell }
    }
