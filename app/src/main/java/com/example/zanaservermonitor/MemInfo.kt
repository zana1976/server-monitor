package com.example.zanaservermonitor

/**
 * ZANA_MEMINFO_V1: Arbeitsspeicher sprachunabhängig auswerten.
 *
 * `free` übersetzt seine Ausgabe (z. B. „Speicher:“ statt „Mem:“ auf deutschen Systemen),
 * daher wurde RAM dort nicht erkannt. Bevorzugt wird /proc/meminfo (immer englisch);
 * `free`-Ausgabe in beliebiger Sprache bleibt als Rückfall.
 */
object MemInfo {
    /** Gesamt und belegt in Bytes, oder null. */
    fun parse(raw: String?): Pair<Double, Double>? {
        if (raw.isNullOrBlank()) return null
        if (raw.contains("MemTotal:")) {
            val kb = raw.lineSequence().mapNotNull { line ->
                val key = line.substringBefore(':', "").trim()
                val v = line.substringAfter(':', "").trim().split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull()
                if (key.isNotEmpty() && v != null) key to v else null
            }.toMap()
            val total = kb["MemTotal"] ?: return null
            val available = kb["MemAvailable"]
                ?: ((kb["MemFree"] ?: 0.0) + (kb["Buffers"] ?: 0.0) + (kb["Cached"] ?: 0.0) + (kb["SReclaimable"] ?: 0.0) - (kb["Shmem"] ?: 0.0))
            if (total <= 0) return null
            val used = (total - available).coerceIn(0.0, total)
            return total * 1024 to used * 1024
        }
        // free -b: erste Datenzeile nach der Kopfzeile, Beschriftung in jeder Sprache.
        val line = raw.lineSequence().map { it.trim() }
            .firstOrNull { l -> l.substringBefore(' ').endsWith(':') && l.split(Regex("\\s+")).size >= 3 } ?: return null
        val f = line.split(Regex("\\s+"))
        val total = f.getOrNull(1)?.toDoubleOrNull() ?: return null
        val used = f.getOrNull(2)?.toDoubleOrNull() ?: return null
        return if (total > 0) total to used else null
    }

    fun percent(raw: String?): Double? = parse(raw)?.let { (t, u) -> u / t * 100.0 }
}
