package com.droxm.tube.data

import java.util.Locale

/** 1500 -> "1,5 K", 2000000 -> "2 M". */
fun compact(n: Long): String = when {
    n < 1_000 -> n.toString()
    n < 1_000_000 -> short(n / 1_000.0, "K")
    n < 1_000_000_000 -> short(n / 1_000_000.0, "M")
    else -> short(n / 1_000_000_000.0, "B")
}

private fun short(value: Double, unit: String): String {
    val text = if (value >= 100) "%.0f".format(Locale.US, value)
    else "%.1f".format(Locale.US, value).removeSuffix(".0")
    return "${text.replace('.', ',')} $unit"
}

fun ago(thenMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val minutes = ((nowMs - thenMs) / 60_000).coerceAtLeast(0)
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> "hace un momento"
        minutes < 60 -> "hace $minutes min"
        hours < 24 -> "hace $hours ${plural(hours, "hora", "horas")}"
        days < 7 -> "hace $days ${plural(days, "día", "días")}"
        days < 30 -> (days / 7).let { "hace $it ${plural(it, "semana", "semanas")}" }
        days < 365 -> (days / 30).let { "hace $it ${plural(it, "mes", "meses")}" }
        else -> (days / 365).let { "hace $it ${plural(it, "año", "años")}" }
    }
}

private fun plural(n: Long, one: String, many: String) = if (n == 1L) one else many

/** 65000 -> "1:05"; con horas, "1:02:03". */
fun clock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
