package com.oakstack.roomdb

import java.math.BigDecimal

/** An amount in the smallest unit of the currency, for example satang or cents. Never a floating point number. */
@JvmInline
public value class Money(public val minorUnits: Long) : Comparable<Money> {
    override fun compareTo(other: Money): Int = minorUnits.compareTo(other.minorUnits)

    /** With two decimals: `1250.00` */
    override fun toString(): String = BigDecimal.valueOf(minorUnits, 2).toPlainString()

    public companion object {
        /** Reads what a person types, `1,250.5` as 1250.50. Null if it is no amount or has more than two decimals. */
        public fun parse(text: String): Money? = try {
            Money(BigDecimal(text.trim().replace(",", "")).movePointRight(2).longValueExact())
        } catch (_: ArithmeticException) {
            null
        } catch (_: NumberFormatException) {
            null
        }
    }
}
