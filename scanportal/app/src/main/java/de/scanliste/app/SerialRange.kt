package de.scanliste.app

import java.math.BigInteger

/**
 * Von–bis-Erfassung: aus zwei Seriennummern mit gleichem Anfang und einer Zahl am Ende alle Nummern
 * dazwischen bilden (beide eingeschlossen, aufsteigend). Gezählt werden nur die Ziffern am Ende;
 * führende Nullen bleiben erhalten (GNXS001 … GNXS115). Reine Funktionen (testbar).
 */
object SerialRange {
    /** Obergrenze je Bereich – schützt vor Fehlscans wie …001 bis …900001. */
    const val MAX = 5000

    sealed class Result {
        data class Ok(val values: List<String>) : Result()
        data class Error(val message: String) : Result()
    }

    private val tail = Regex("^(.*?)(\\d+)$")

    /** Endet [value] auf Ziffern (sonst kann es nicht Anfang eines Bereichs sein)? */
    fun hasNumber(value: String) = tail.matches(value.trim())

    fun expand(from: String, to: String): Result {
        val a = from.trim()
        val b = to.trim()
        val ma = tail.matchEntire(a) ?: return Result.Error("„$a“ endet nicht auf Ziffern – kein Bereich möglich.")
        val mb = tail.matchEntire(b) ?: return Result.Error("„$b“ endet nicht auf Ziffern – kein Bereich möglich.")
        val (pa, da) = ma.destructured
        val (pb, db) = mb.destructured
        if (pa != pb) {
            return Result.Error("Anfang passt nicht: „$a“ und „$b“ müssen bis auf die Zahl am Ende gleich sein.")
        }
        val width = when {
            da.length == db.length -> da.length
            // unterschiedliche Länge nur ohne führende Nullen (z. B. 9 bis 10), sonst ist die Stellenzahl unklar
            (da.length > 1 && da[0] == '0') || (db.length > 1 && db[0] == '0') ->
                return Result.Error("Stellenzahl unterschiedlich: „$da“ und „$db“. Beide Nummern brauchen gleich viele Ziffern am Ende.")
            else -> 0
        }
        val x = BigInteger(da)
        val y = BigInteger(db)
        val lo = x.min(y)
        val hi = x.max(y)
        val count = hi.subtract(lo).add(BigInteger.ONE)
        if (count > BigInteger.valueOf(MAX.toLong())) {
            return Result.Error("Bereich zu groß: $count Nummern (höchstens $MAX). Bitte beide Scans prüfen.")
        }
        val out = ArrayList<String>(count.toInt())
        var n = lo
        while (n <= hi) {
            out += pa + n.toString().padStart(width, '0')
            n = n.add(BigInteger.ONE)
        }
        return Result.Ok(out)
    }
}
