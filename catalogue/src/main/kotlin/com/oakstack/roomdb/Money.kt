package com.oakstack.roomdb

import java.math.BigDecimal

/** An amount in the smallest unit of the currency, for example satang or cents. Never a floating point number. */
@JvmInline
public value class Money(public val minorUnits: Long) : Comparable<Money> {
    override fun compareTo(other: Money): Int = minorUnits.compareTo(other.minorUnits)

    /** With two decimals: `1250.00` */
    override fun toString(): String = BigDecimal.valueOf(minorUnits, 2).toPlainString()

    public companion object {
        /**
         * Reads what a person types, `1,250.5` as 1250.50. Null if it is no amount or has more than two decimals.
         *
         * A comma only separates thousands. `12,50` is refused: in half of the world it means 12.50, and
         * reading it as 1250 would make the price a hundred times as high.
         */
        public fun parse(text: String): Money? = try {
            val amount = text.trim().takeIf(AMOUNT::matches)?.replace(",", "")
            amount?.let { Money(BigDecimal(it).movePointRight(2).longValueExact()) }
        } catch (_: ArithmeticException) {
            null
        } catch (_: NumberFormatException) {
            null
        }

        private val AMOUNT = Regex("""[-+]?(\p{Nd}{1,3}(,\p{Nd}{3})+|\p{Nd}*)(\.\p{Nd}*)?""")
    }
}
