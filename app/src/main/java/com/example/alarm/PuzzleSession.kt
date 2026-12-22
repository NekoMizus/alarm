package com.example.alarm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.random.Random

internal enum class Puzzle { Order, Arithmetic, Odd, Pairs }

internal data class Board(
    val puzzle: Puzzle,
    val tiles: List<Int>,
    val question: String = "",
    val answer: Int = -1,
    val solved: Set<Int> = emptySet(),
    val missed: Set<Int> = emptySet(),
    val open: List<Int> = emptyList(),
) {
    fun enabled(index: Int) =
        index in tiles.indices && index !in solved && index !in missed && index !in open

    companion object {
        fun deal(puzzle: Puzzle, random: Random, previousAnswer: Int = -1): Board = when (puzzle) {
            Puzzle.Order -> Board(puzzle, (1..24).shuffled(random).take(6))
            Puzzle.Arithmetic -> {
                val a = random.nextInt(6, 16)
                val b = random.nextInt(1, 6)
                val add = random.nextBoolean()
                val answer = if (add) a + b else a - b
                val question = if (add) "$a + $b" else "$a − $b"
                val start = (answer - random.nextInt(6)).coerceAtLeast(0)
                val tiles = ((start until start + 6) - answer).shuffled(random).toMutableList()
                tiles.add(((0..5) - previousAnswer).random(random), answer)
                Board(puzzle, tiles, question, answer)
            }
            Puzzle.Odd -> {
                val (a, b) = (1..9).shuffled(random)
                val answer = a * 10 + b
                val odd = ((0..5) - previousAnswer).random(random)
                Board(puzzle, List(6) { if (it == odd) answer else b * 10 + a }, answer = answer)
            }
            Puzzle.Pairs -> {
                val pairs = (1..9).shuffled(random).take(3)
                Board(puzzle, (pairs + pairs).shuffled(random))
            }
        }
    }

    // A finished board is immediately replaced. No puzzle has a win quota.
    fun play(index: Int, random: Random): Board {
        if (!enabled(index)) return this
        fun match(indices: Set<Int>): Board {
            val done = solved + indices
            return if (done.size == tiles.size) deal(puzzle, random)
            else copy(solved = done, missed = emptySet(), open = emptyList())
        }
        return when (puzzle) {
            Puzzle.Order -> {
                val smallest = tiles.indices.filterNot { it in solved }.minOf { tiles[it] }
                if (tiles[index] == smallest) match(setOf(index)) else copy(missed = missed + index)
            }
            Puzzle.Arithmetic, Puzzle.Odd ->
                if (tiles[index] == answer) deal(puzzle, random, index) else copy(missed = missed + index)
            Puzzle.Pairs -> when {
                open.size != 1 -> copy(open = listOf(index))
                tiles[index] == tiles[open.first()] -> match(setOf(open.first(), index))
                else -> copy(open = open + index)
            }
        }
    }
}

internal data class PlayProgress(val streakMs: Long, val totalMs: Long, val moves: Int)

internal class PuzzleSession(
    savedTotal: Long = 0,
    private val random: Random = Random.Default,
    private val onProgress: (Long, Boolean) -> Unit = { _, _ -> },
) {
    companion object { const val ROUND_MS = 15_000L }

    private val time = PlayTime(savedTotal)
    private val deck = mutableListOf<Puzzle>()
    private var deadline = 0L
    private var running = false
    var board by mutableStateOf(nextBoard(null))
        private set
    var secondsLeft by mutableStateOf((ROUND_MS / 1000).toInt())
        private set
    var progress by mutableStateOf(PlayProgress(0, savedTotal, 0))
        private set
    val complete get() = time.isComplete

    private fun nextBoard(previous: Puzzle?): Board {
        if (deck.isEmpty()) {
            deck.addAll(Puzzle.entries.shuffled(random))
            if (deck.first() == previous) deck.add(deck.removeAt(0))
        }
        return Board.deal(deck.removeAt(0), random)
    }

    fun resume(now: Long) {
        running = true
        if (deadline == 0L) deadline = now + ROUND_MS
        tick(now)
    }

    fun pause() {
        running = false
        if (complete) return
        time.pause()
        updateProgress()
    }

    fun tick(now: Long) {
        if (!running || complete) return
        if (now >= deadline) {
            board = nextBoard(board.puzzle)
            deadline = now + ROUND_MS - (now - deadline) % ROUND_MS
        }
        secondsLeft = ((deadline - now + 999) / 1000).toInt()
        time.expire(now)
        updateProgress()
    }

    fun play(shown: Board, index: Int, now: Long) {
        if (!running || complete) return
        tick(now)
        // A queued tap must never answer a new prompt.
        if (shown !== board || !shown.enabled(index)) return
        board = shown.play(index, random)
        val before = time.totalMs
        time.move(now, index)
        updateProgress()
        if (time.totalMs != before) onProgress(time.totalMs, complete)
    }

    private fun updateProgress() {
        progress = PlayProgress(time.streakMs, time.totalMs, time.moves)
    }
}
