package compendium.rules

import kotlinx.serialization.Serializable

/** Dice notation such as 2d6+3. */
@Serializable
data class DiceExpr(val count: Int, val sides: Int, val bonus: Int = 0) {
    val average: Double get() = count * (sides + 1) / 2.0 + bonus

    override fun toString() = "${count}d$sides" + when {
        bonus > 0 -> "+$bonus"
        bonus < 0 -> "$bonus"
        else -> ""
    }

    companion object {
        private val pattern = Regex("""(\d+)d(\d+)([+-]\d+)?""")

        fun parse(text: String): DiceExpr {
            val match = requireNotNull(pattern.matchEntire(text.replace(" ", ""))) { "Not dice notation: $text" }
            val (count, sides, bonus) = match.destructured
            return DiceExpr(count.toInt(), sides.toInt(), bonus.ifEmpty { "0" }.toInt())
        }
    }
}

@Serializable
enum class RollMode {
    NORMAL, ADVANTAGE, DISADVANTAGE;

    companion object {
        /** Any number of sources on both sides cancel out to a normal roll. */
        fun of(advantage: Boolean, disadvantage: Boolean) = when {
            advantage && !disadvantage -> ADVANTAGE
            disadvantage && !advantage -> DISADVANTAGE
            else -> NORMAL
        }
    }
}

/** [dice] are the dice as they finally lay; [kept] is the one that counts. */
@Serializable
data class D20(val dice: List<Int>, val kept: Int, val mode: RollMode, val rerolledOne: Boolean = false)

@Serializable
data class Rolled(val dice: List<Int>, val bonus: Int) {
    val total: Int get() = dice.sum() + bonus
}

/**
 * The only source of chance. [state] is saved with the fight, so a reloaded fight rolls on exactly
 * as it would have. Values in [loaded] are used before any real roll: that is how a DM sets a roll.
 */
class Dice(state: Long, loaded: List<Int> = emptyList()) {
    var state: Long = state
        private set
    private val queue = ArrayDeque(loaded)
    val loaded: List<Int> get() = queue.toList()
    fun load(rolls: List<Int>) { queue.addAll(rolls) }

    fun die(sides: Int): Int {
        queue.removeFirstOrNull()?.let { return it.coerceIn(1, sides) }
        // SplitMix64, with rejection so that every face is equally likely.
        while (true) {
            state += -0x61c8864680b583ebL
            var z = state
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            z = (z xor (z ushr 31)) ushr 1
            if (z < Long.MAX_VALUE - Long.MAX_VALUE % sides) return (z % sides).toInt() + 1
        }
    }

    fun d20(mode: RollMode, lucky: Boolean = false): D20 {
        val dice = MutableList(if (mode == RollMode.NORMAL) 1 else 2) { die(20) }
        val one = if (lucky) dice.indexOf(1) else -1
        if (one >= 0) dice[one] = die(20)
        val kept = if (mode == RollMode.DISADVANTAGE) dice.min() else dice.max()
        return D20(dice, kept, mode, rerolledOne = one >= 0)
    }

    fun roll(expr: DiceExpr, crit: Boolean = false) =
        Rolled(List(if (crit) expr.count * 2 else expr.count) { die(expr.sides) }, expr.bonus)
}
