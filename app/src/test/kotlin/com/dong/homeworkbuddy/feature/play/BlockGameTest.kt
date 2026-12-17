package com.dong.homeworkbuddy.feature.play

import com.dong.homeworkbuddy.feature.review.CardOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockGameTest {
    @Test
    fun pieceCountsMatchTheApprovedRules() {
        assertEquals(3, PlayRules.piecesFor(CardOutcome.FIRST_TRY))
        assertEquals(1, PlayRules.piecesFor(CardOutcome.AFTER_HINT))
        assertEquals(0, PlayRules.piecesFor(CardOutcome.SHOWN_ANSWER))
        assertEquals(0, PlayRules.piecesFor(CardOutcome.NOT_GRADED))
        assertEquals(0, PlayRules.piecesFor(CardOutcome.SKIPPED))
        assertEquals(PlayRules.FIRST_TRY_TEXT, PlayRules.awardText(CardOutcome.FIRST_TRY))
        assertEquals(PlayRules.AFTER_HINT_TEXT, PlayRules.awardText(CardOutcome.AFTER_HINT))
        assertEquals("", PlayRules.awardText(CardOutcome.SHOWN_ANSWER))
    }

    @Test
    fun pointsAddCellsLinesAndOneComboBonus() {
        assertEquals(4, PlayRules.points(cellsPlaced = 4, lines = 0))
        assertEquals(11, PlayRules.points(cellsPlaced = 1, lines = 1))
        assertEquals(41, PlayRules.points(cellsPlaced = 1, lines = 2))
        assertEquals(51, PlayRules.points(cellsPlaced = 1, lines = 3))
        assertEquals("Điểm xếp hình: 42", PlayRules.scoreLine(42))
    }

    @Test
    fun shapesStayInOneDirectionAndStartAtTheTopLeft() {
        assertEquals(listOf(Cell(0, 0), Cell(0, 1)), PieceKind.DOMINO.cells())
        assertEquals(listOf(Cell(0, 0), Cell(0, 1), Cell(0, 2), Cell(0, 3)), PieceKind.I4.cells())
        PieceKind.entries.forEach { kind ->
            val cells = kind.cells()
            assertEquals(cells.toSet().size, cells.size)
            assertEquals(0, cells.minOf { it.row })
            assertEquals(0, cells.minOf { it.col })
        }
    }

    @Test
    fun newBoardIsEmptyAndTheSameSeedDealsTheSameShapes() {
        val game = BlockGame.new(seed = 7)
        assertEquals(8, game.size)
        assertEquals(0, game.score)
        assertFalse(game.locked)
        assertTrue(game.tray.isEmpty())
        assertTrue(game.grid.all { row -> row.all { it == null } })

        val first = BlockGame.new(7).deal(3)
        val second = BlockGame.new(7).deal(3)
        assertEquals(first.tray.map { it.kind to it.color }, second.tray.map { it.kind to it.color })
        assertEquals(listOf(BlockColor.BLUE, BlockColor.AMBER, BlockColor.GREEN), first.tray.map { it.color })
        assertEquals(listOf(1, 2, 3), first.tray.map { it.id })
    }

    @Test
    fun everyShapeFitsInTheTopLeftOfAnEmptyBoardAndScoresItsCells() {
        PieceKind.entries.forEach { kind ->
            val game = gameWith(tray = listOf(piece(1, kind)))
            val placed = game.place(1, 0, 0)
            assertTrue(kind.name, placed.placed)
            assertEquals(kind.cells().size, placed.game.score)
            assertTrue(placed.game.tray.isEmpty())
            assertFalse(placed.game.locked)
        }
    }

    @Test
    fun aWideShapeCannotHangOffTheRightEdge() {
        val game = gameWith(tray = listOf(piece(1, PieceKind.I4)))
        val missed = game.place(1, 0, 5)
        assertFalse(missed.placed)
        assertSame(game, missed.game)

        val placed = game.place(1, 0, 4)
        assertTrue(placed.placed)
        assertEquals(4, placed.game.score)
        assertEquals(BlockColor.BLUE, placed.game.grid[0][4])
        assertEquals(BlockColor.BLUE, placed.game.grid[0][7])
    }

    @Test
    fun overlapAndAnUnknownShapeDoNotChangeTheBoard() {
        val game = gameWith(
            grid = filled { row, col -> if (row == 0 && col == 0) BlockColor.TEAL else null },
            tray = listOf(piece(1, PieceKind.MONO)),
            score = 9,
        )
        val overlap = game.place(1, 0, 0)
        assertFalse(overlap.placed)
        assertSame(game, overlap.game)
        assertEquals(9, overlap.game.score)

        val missing = game.place(99, 1, 1)
        assertSame(game, missing.game)
    }

    @Test
    fun aFullRowClearsAndScoresTheLine() {
        val game = gameWith(
            grid = filled { row, col -> if (row == 0 && col < 7) BlockColor.BLUE else null },
            tray = listOf(piece(1, PieceKind.MONO, BlockColor.AMBER)),
        )
        val placed = game.place(1, 0, 7)
        assertTrue(placed.placed)
        assertEquals(1, placed.linesCleared)
        assertEquals(11, placed.game.score)
        assertTrue(placed.game.grid[0].all { it == null })
        assertFalse(placed.game.locked)
    }

    @Test
    fun aRowAndAColumnClearTogetherAndKeepTheOtherCells() {
        val game = gameWith(
            grid = filled { row, col ->
                when {
                    row == 3 && col == 3 -> BlockColor.PURPLE
                    row == 0 && col < 7 -> BlockColor.BLUE
                    col == 7 && row > 0 -> BlockColor.GREEN
                    else -> null
                }
            },
            tray = listOf(piece(1, PieceKind.MONO)),
        )
        val placed = game.place(1, 0, 7)
        assertEquals(2, placed.linesCleared)
        assertEquals(41, placed.game.score)
        assertTrue(placed.game.grid[0].all { it == null })
        assertTrue(placed.game.grid.all { it[7] == null })
        assertEquals(BlockColor.PURPLE, placed.game.grid[3][3])
    }

    @Test
    fun dealingOntoAFullBoardLocksAndDropsTheShapes() {
        val game = gameWith(
            grid = filled { _, _ -> BlockColor.BLUE },
            queue = listOf(PieceKind.MONO),
            score = 5,
        )
        val dealt = game.deal(1)
        assertTrue(dealt.locked)
        assertTrue(dealt.tray.isEmpty())
        assertEquals(5, dealt.score)
        assertSame(dealt, dealt.deal(3))
        assertSame(game, game.deal(0))
    }

    @Test
    fun aShapeThatStillFitsIsKeptAndABlockedLeftoverLocksTheBoard() {
        val oneHole = filled { row, col -> if (row == 0 && col == 0) null else BlockColor.BLUE }
        val kept = gameWith(grid = oneHole, queue = listOf(PieceKind.MONO)).deal(1)
        assertFalse(kept.locked)
        assertEquals(1, kept.tray.size)
        assertEquals(PieceKind.MONO, kept.tray.single().kind)

        val blocked = gameWith(grid = oneHole, queue = listOf(PieceKind.SQUARE)).deal(1)
        assertTrue(blocked.locked)
        assertTrue(blocked.tray.isEmpty())

        // Three single gaps, so the block does not finish a line, and no 2×2 is empty for the square.
        val gaps = filled { row, col ->
            val open = (row == 0 && col == 0) || (row == 0 && col == 2) || (row == 2 && col == 0)
            if (open) null else BlockColor.BLUE
        }
        val both = gameWith(
            grid = gaps,
            tray = listOf(piece(1, PieceKind.MONO), piece(2, PieceKind.SQUARE, BlockColor.GREEN)),
        )
        val placed = both.place(1, 0, 0)
        assertTrue(placed.placed)
        assertEquals(0, placed.linesCleared)
        assertTrue(placed.game.locked)
        assertTrue(placed.game.tray.isEmpty())
        assertEquals(1, placed.game.score)
    }

    @Test
    fun theQueueRefillsWhenADealNeedsMoreShapes() {
        val dealt = gameWith(queue = listOf(PieceKind.MONO), nextId = 4).deal(3)
        assertEquals(3, dealt.tray.size)
        assertEquals(listOf(4, 5, 6), dealt.tray.map { it.id })
        assertEquals(PieceKind.MONO, dealt.tray.first().kind)
    }

    @Test
    fun firstTryDealsThreeShapesOnceAndALaterCardAddsMore() {
        val model = PlayViewModel()
        model.onFeedback("session-a", "card-1", CardOutcome.FIRST_TRY)
        assertEquals(3, model.uiState.value.tray.size)
        assertEquals("card-1", model.uiState.value.boardItemId)
        assertEquals(PlayRules.FIRST_TRY_TEXT, model.uiState.value.awardText)

        model.onFeedback("session-a", "card-1", CardOutcome.FIRST_TRY)
        assertEquals(3, model.uiState.value.tray.size)

        model.onFeedback("session-a", "card-2", CardOutcome.AFTER_HINT)
        assertEquals(4, model.uiState.value.tray.size)
        assertEquals("card-2", model.uiState.value.boardItemId)
    }

    @Test
    fun theSameSessionIdDealsTheSameFirstShapes() {
        val left = PlayViewModel()
        val right = PlayViewModel()
        left.onFeedback("same-session", "card", CardOutcome.FIRST_TRY)
        right.onFeedback("same-session", "card", CardOutcome.FIRST_TRY)
        assertEquals(
            left.uiState.value.tray.map { it.kind to it.color },
            right.uiState.value.tray.map { it.kind to it.color },
        )
    }

    @Test
    fun aShownAnswerDoesNotOpenTheBoard() {
        val model = PlayViewModel()
        model.onFeedback("session", "card", CardOutcome.SHOWN_ANSWER)
        assertTrue(model.uiState.value.tray.isEmpty())
        assertNull(model.uiState.value.boardItemId)
        assertFalse(model.uiState.value.locked)
        assertEquals(0, model.uiState.value.score)
    }

    @Test
    fun aTapPlacesOnlyTheSelectedShapeAndABlockedTapDoesNotScore() {
        val model = PlayViewModel()
        model.onFeedback("session", "card", CardOutcome.FIRST_TRY)
        val before = model.uiState.value
        model.tapCell(0, 0)
        assertEquals(before, model.uiState.value)

        val first = before.tray.first()
        model.select(first.id)
        assertEquals(first.id, model.uiState.value.selectedId)
        model.select(first.id)
        assertNull(model.uiState.value.selectedId)

        model.select(first.id)
        model.tapCell(0, 0)
        val placed = model.uiState.value
        assertEquals(first.kind.cells().size, placed.score)
        assertEquals(2, placed.tray.size)
        assertNull(placed.selectedId)
        assertEquals("card", placed.boardItemId)

        val second = placed.tray.first()
        model.select(second.id)
        model.tapCell(0, 0)
        val rejected = model.uiState.value
        assertEquals(PlayRules.REJECT_TEXT, rejected.rejectText)
        assertEquals(placed.score, rejected.score)
        assertEquals(2, rejected.tray.size)
        assertEquals(second.id, rejected.selectedId)
    }

    private fun piece(id: Int, kind: PieceKind, color: BlockColor = BlockColor.BLUE) = TrayPiece(id, kind, color)

    private fun filled(paint: (Int, Int) -> BlockColor?): List<List<BlockColor?>> =
        List(PlayRules.BOARD_SIZE) { row -> List(PlayRules.BOARD_SIZE) { col -> paint(row, col) } }

    private fun gameWith(
        grid: List<List<BlockColor?>> = BlockGame.emptyGrid(),
        tray: List<TrayPiece> = emptyList(),
        score: Int = 0,
        queue: List<PieceKind> = emptyList(),
        nextId: Int = 1,
    ) = BlockGame(
        grid = grid,
        tray = tray,
        score = score,
        locked = false,
        queue = queue,
        seed = 1,
        nextId = nextId,
        colorIndex = 0,
    )
}
