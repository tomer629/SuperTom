package com.tomer629.supertom.heartrate

import kotlin.math.roundToInt

fun maxHr(age: Int?, highest: Int?, override: Int?) =
    override ?: maxOf(highest ?: 0, age?.let { (208 - 0.7 * it).roundToInt() } ?: 185)

fun targetHr(restingAverage: Double, maxHr: Int, fraction: Double): Int {
    require(fraction in 0.0..1.0 && restingAverage in 0.0..maxHr.toDouble())
    return ((maxHr - restingAverage) * fraction + restingAverage).roundToInt()
}

const val STRENGTH_REST = 0.50
const val DESK_BREAK = 0.40
