package com.example.tetris.game

import kotlin.random.Random

/**
 * Steinformen inkl. aller vier Rotationszustände und SRS-Wall-Kicks.
 * Koordinaten: x nach rechts, y nach UNTEN (Zeile 0 = oben).
 */
object Tetromino {

    /** Kantenlänge der Bounding-Box je Stein (I=4, O=2, sonst 3). */
    private val BOX = intArrayOf(4, 2, 3, 3, 3, 3, 3)

    /** Spawn-Zustand (Rotation 0) als (x,y)-Paare. */
    private val SPAWN: Array<IntArray> = arrayOf(
        intArrayOf(0, 1, 1, 1, 2, 1, 3, 1), // I
        intArrayOf(0, 0, 1, 0, 0, 1, 1, 1), // O
        intArrayOf(1, 0, 0, 1, 1, 1, 2, 1), // T
        intArrayOf(1, 0, 2, 0, 0, 1, 1, 1), // S
        intArrayOf(0, 0, 1, 0, 1, 1, 2, 1), // Z
        intArrayOf(0, 0, 0, 1, 1, 1, 2, 1), // J
        intArrayOf(2, 0, 0, 1, 1, 1, 2, 1), // L
    )

    /** cells[type][rot] = IntArray(8) mit x0,y0,x1,y1,... */
    private val CELLS: Array<Array<IntArray>> = Array(7) { t ->
        val n = BOX[t]
        val states = arrayOfNulls<IntArray>(4)
        var cur = SPAWN[t]
        for (r in 0 until 4) {
            states[r] = cur
            // Rotation im Uhrzeigersinn innerhalb der Box: (x,y) -> (n-1-y, x)
            val next = IntArray(8)
            for (i in 0 until 4) {
                next[i * 2] = n - 1 - cur[i * 2 + 1]
                next[i * 2 + 1] = cur[i * 2]
            }
            cur = next
        }
        Array(4) { states[it]!! }
    }

    fun cells(type: PieceType, rot: Int): IntArray = CELLS[type.ordinal][rot]
    fun boxSize(type: PieceType): Int = BOX[type.ordinal]

    // --- SRS-Kick-Tabellen (Original in y-nach-oben, wird beim Laden in y-nach-unten umgerechnet) ---
    private fun key(from: Int, to: Int) = from * 4 + to

    private val JLSTZ_RAW = mapOf(
        key(0, 1) to intArrayOf(0, 0, -1, 0, -1, 1, 0, -2, -1, -2),
        key(1, 0) to intArrayOf(0, 0, 1, 0, 1, -1, 0, 2, 1, 2),
        key(1, 2) to intArrayOf(0, 0, 1, 0, 1, -1, 0, 2, 1, 2),
        key(2, 1) to intArrayOf(0, 0, -1, 0, -1, 1, 0, -2, -1, -2),
        key(2, 3) to intArrayOf(0, 0, 1, 0, 1, 1, 0, -2, 1, -2),
        key(3, 2) to intArrayOf(0, 0, -1, 0, -1, -1, 0, 2, -1, 2),
        key(3, 0) to intArrayOf(0, 0, -1, 0, -1, -1, 0, 2, -1, 2),
        key(0, 3) to intArrayOf(0, 0, 1, 0, 1, 1, 0, -2, 1, -2),
    )
    private val I_RAW = mapOf(
        key(0, 1) to intArrayOf(0, 0, -2, 0, 1, 0, -2, -1, 1, 2),
        key(1, 0) to intArrayOf(0, 0, 2, 0, -1, 0, 2, 1, -1, -2),
        key(1, 2) to intArrayOf(0, 0, -1, 0, 2, 0, -1, 2, 2, -1),
        key(2, 1) to intArrayOf(0, 0, 1, 0, -2, 0, 1, -2, -2, 1),
        key(2, 3) to intArrayOf(0, 0, 2, 0, -1, 0, 2, 1, -1, -2),
        key(3, 2) to intArrayOf(0, 0, -2, 0, 1, 0, -2, -1, 1, 2),
        key(3, 0) to intArrayOf(0, 0, 1, 0, -2, 0, 1, -2, -2, 1),
        key(0, 3) to intArrayOf(0, 0, -1, 0, 2, 0, -1, 2, 2, -1),
    )
    private val NO_KICK = intArrayOf(0, 0)

    private fun toYDown(m: Map<Int, IntArray>): Array<IntArray> = Array(16) { k ->
        val raw = m[k] ?: return@Array NO_KICK
        IntArray(raw.size) { i -> if (i % 2 == 1) -raw[i] else raw[i] }
    }

    private val JLSTZ_KICKS = toYDown(JLSTZ_RAW)
    private val I_KICKS = toYDown(I_RAW)

    /** Liefert die Kick-Offsets (dx,dy,dx,dy,...) für eine Rotation from -> to. */
    fun kicks(type: PieceType, from: Int, to: Int): IntArray = when (type) {
        PieceType.O -> NO_KICK
        PieceType.I -> I_KICKS[key(from, to)]
        else -> JLSTZ_KICKS[key(from, to)]
    }
}

/** 7-Bag-Zufallsgenerator: jeder Stein genau einmal pro Beutel. */
class BagRandomizer(seed: Long) {
    private val random = Random(seed)
    private val bag = ArrayList<PieceType>(7)

    fun next(): PieceType {
        if (bag.isEmpty()) {
            bag.addAll(PieceType.entries)
            bag.shuffle(random)
        }
        return bag.removeAt(bag.size - 1)
    }
}

/** Der aktuell fallende Stein. */
class ActivePiece(val type: PieceType, var rot: Int, var x: Int, var y: Int)
