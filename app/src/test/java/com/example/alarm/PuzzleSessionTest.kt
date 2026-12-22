package com.example.alarm

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PuzzleSessionTest {
    @Test fun strayTapsAndIdleTimeNeverEarnCredit() {
        val time = PlayTime(0, PuzzleTiming())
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
        val time = PlayTime(0, PuzzleTiming())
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
        val time = PlayTime(0, PuzzleTiming())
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
        val time = PlayTime(0, PuzzleTiming())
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
        val games = List(Puzzle.entries.size * 10) { i ->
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
        games.chunked(Puzzle.entries.size).forEach { assertEquals(Puzzle.entries.toSet(), it.toSet()) }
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

    @Test fun customGoalsGapAndRoundAreIndependent() {
        val timing = PuzzleTiming(nonstop = 8, total = 12, round = 5, gap = 2)
        val session = PuzzleSession(timing = timing, random = Random(3))
        session.resume(0)
        val first = session.board
        session.tick(4999)
        assertEquals(1, session.secondsLeft)
        session.tick(5000)
        assertEquals(5, session.secondsLeft)
        assertNotEquals(first.puzzle, session.board.puzzle)

        val time = PlayTime(0, timing)
        repeat(4) { time.move(it * 2000L, it) }
        assertEquals(6000L, time.streakMs)
        time.expire(8001)
        assertEquals(0L, time.streakMs)
        repeat(3) { time.move(9000 + it * 2000L, it) }
        assertFalse(time.isComplete)
        time.move(15_000, 3)
        assertEquals(12_000L, time.totalMs)
        assertTrue(time.isComplete)
    }

    @Test fun bubblesRespawnInFreshLocationsAndEarnTimeEvenWhenReusingAnIndex() {
        val session = PuzzleSession(random = Random(5))
        session.resume(0)
        while (session.board.puzzle != Puzzle.Bubbles) session.nextPracticeGame(0)
        repeat(12) { i ->
            val before = session.board
            val now = i * 1000L
            session.play(before, 0, now)
            val after = session.board
            assertEquals(4, after.tiles.toSet().size)
            assertTrue(after.tiles.all { it in Board.bubbleSlots })
            assertFalse(after.tiles.first() in before.tiles)
            assertEquals(before.tiles.drop(1), after.tiles.drop(1))
            session.play(before, 1, now + 500)
            assertSame(after, session.board)
        }
        assertEquals(11000L, session.progress.streakMs)
    }

    @Test fun everyPuzzleCanBePlayedAndDealsAgain() {
        val random = Random(8)
        repeat(50) {
            for (game in Puzzle.entries) {
                var board = Board.deal(game, random)
                val tiles = board.tiles
                val solution = when (game) {
                    Puzzle.Bubbles -> listOf(0)
                    Puzzle.Swipe -> listOf(board.answer)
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
                if (game != Puzzle.Pairs && game != Puzzle.Bubbles) {
                    val miss = (solution.first() + 1) % tiles.size
                    board = board.play(miss, random)
                    assertFalse(board.enabled(miss))
                    assertSame(board, board.play(miss, random))
                }
                for (index in solution) {
                    assertTrue(board.enabled(index))
                    board = board.play(index, random)
                }
                assertEquals(game, board.puzzle)
                if (game == Puzzle.Swipe) assertNotEquals(solution.first(), board.answer)
                assertNotSame(tiles, board.tiles)
                assertTrue(board.solved.isEmpty() && board.open.isEmpty() && board.missed.isEmpty())
            }
        }
    }
}
