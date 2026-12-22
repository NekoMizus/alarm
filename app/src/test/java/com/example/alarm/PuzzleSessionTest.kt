package com.example.alarm

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PuzzleSessionTest {
    @Test fun strayTapsAndIdleTimeNeverEarnCredit() {
        val time = PlayTime(0)
        repeat(30) {
            time.move(it * 10_000L, 0)
            time.move(it * 10_000L + 1_500, 1)
        }
        assertEquals(0L, time.totalMs)
        repeat(70) { time.move(300_000L + it * 1_000, 2) }
        assertEquals(0L, time.totalMs)
        repeat(200) { time.move(380_000L + it * 100, it % 6) }
        assertEquals(0L, time.totalMs)
        time.expire(404_001)
        assertEquals(0, time.moves)
        assertFalse(time.isComplete)
    }

    @Test fun thirdMoveConfirmsTheTimeAndIdleResetsOnlyTheStreak() {
        val time = PlayTime(0)
        time.move(100, 0)
        time.move(700, 1)
        assertEquals(0L, time.totalMs)
        time.move(1_500, 2)
        assertEquals(1_400L, time.totalMs)
        time.expire(5_500)
        assertEquals(1_400L, time.streakMs)
        time.expire(5_501)
        assertEquals(0L, time.streakMs)
        assertEquals(1_400L, time.totalMs)
    }

    @Test fun fullMinuteNeedsAFinalMoveAndSupportsThinkingTime() {
        val time = PlayTime(0)
        repeat(15) { time.move(it * 4_000L, it % 6) }
        time.move(59_800, 3)
        assertEquals(59_800L, time.streakMs)
        time.expire(60_000)
        assertFalse(time.isComplete)
        time.move(60_000, 4)
        assertEquals(60_000L, time.streakMs)
        assertTrue(time.isComplete)
    }

    @Test fun breaksKeepOnlyConfirmedTimeAndRequireThreeNewMoves() {
        val time = PlayTime(0)
        repeat(3) { run ->
            val start = run * 50_000L
            time.move(start, 0)
            time.move(start + 1_000, 1)
            assertEquals(0L, time.streakMs)
            assertEquals(run * 40_000L, time.totalMs)
            for (i in 2..39) time.move(start + i * 1_000, i % 6)
            assertFalse(time.isComplete)
            time.move(start + 40_000, 4)
            assertEquals(40_000L, time.streakMs)
        }
        assertEquals(120_000L, time.totalMs)
        assertTrue(time.isComplete)
    }

    @Test fun gamesShuffleWithoutRepeatsAndRejectStaleTaps() {
        val session = PuzzleSession(random = Random(1))
        session.resume(500)
        val games = List(40) { i ->
            val board = session.board
            val end = 500 + (i + 1) * 15_000L
            session.tick(end - 1)
            assertSame(board, session.board)
            assertEquals(1, session.secondsLeft)
            session.play(board, 0, end)
            assertEquals(15, session.secondsLeft)
            assertNotEquals(board.puzzle, session.board.puzzle)
            board.puzzle
        }
        games.chunked(4).forEach { assertEquals(Puzzle.entries.toSet(), it.toSet()) }
        assertEquals(0, session.progress.moves)
    }

    @Test fun playingAcrossGamesCountsMistakesButPausingStopsCredit() {
        val session = PuzzleSession(random = Random(2))
        session.resume(0)
        for (i in 0..20) {
            val now = i * 1000L
            session.tick(now)
            val board = session.board
            val index = board.tiles.indices.first { board.enabled(it) }
            session.play(board, index, now)
            session.play(board, index, now + 200)
        }
        assertTrue(session.progress.streakMs >= 15_000)
        val saved = session.progress.totalMs
        session.pause()
        session.play(session.board, 2, 21_000)
        session.resume(21_500)
        assertEquals(0L, session.progress.streakMs)
        assertEquals(saved, session.progress.totalMs)
        assertEquals(0, session.progress.moves)
    }

    @Test fun everyPuzzleCanBePlayedAndDealsAgain() {
        val random = Random(8)
        repeat(50) {
            for (game in Puzzle.entries) {
                var board = Board.deal(game, random)
                val tiles = board.tiles
                val solution = when (game) {
                    Puzzle.Order -> tiles.indices.sortedBy { tiles[it] }
                    Puzzle.Arithmetic -> {
                        val (a, op, b) = board.question.split(" ")
                        val answer = if (op == "+") a.toInt() + b.toInt() else a.toInt() - b.toInt()
                        listOf(tiles.indices.single { tiles[it] == answer })
                    }
                    Puzzle.Odd -> listOf(tiles.indices.single { i -> tiles.count { it == tiles[i] } == 1 })
                    Puzzle.Pairs -> {
                        assertEquals(setOf(2), tiles.groupingBy { it }.eachCount().values.toSet())
                        tiles.indices.sortedBy { tiles[it] }
                    }
                }
                if (game != Puzzle.Pairs) {
                    val miss = (solution.first() + 1) % 6
                    board = board.play(miss, random)
                    assertFalse(board.enabled(miss))
                    assertSame(board, board.play(miss, random))
                }
                for (index in solution) {
                    assertTrue(board.enabled(index))
                    board = board.play(index, random)
                }
                assertEquals(game, board.puzzle)
                assertNotSame(tiles, board.tiles)
                assertTrue(board.solved.isEmpty() && board.open.isEmpty() && board.missed.isEmpty())
            }
        }
    }
}
