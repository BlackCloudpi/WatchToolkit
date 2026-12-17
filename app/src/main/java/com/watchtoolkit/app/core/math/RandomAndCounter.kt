package com.watchtoolkit.app.core.math

import java.security.SecureRandom
import java.util.Random

enum class CoinSide(val label: String) {
    HEADS("Heads"),
    TAILS("Tails");

    companion object {
        fun fromStored(value: String?): CoinSide? = entries.firstOrNull { it.name == value }
    }
}

class FairRandom(private val random: Random = SecureRandom()) {
    fun rollD6(): Int = random.nextInt(6) + 1

    fun flipCoin(): CoinSide = if (random.nextBoolean()) CoinSide.HEADS else CoinSide.TAILS
}

object CounterMath {
    fun increment(current: Int): Int = if (current == Int.MAX_VALUE) current else current + 1

    fun decrement(current: Int): Int = if (current == Int.MIN_VALUE) current else current - 1

    fun reset(): Int = 0
}
