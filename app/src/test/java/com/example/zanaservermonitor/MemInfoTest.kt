package com.example.zanaservermonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Läuft in der CI bei jedem Build: RAM-Auswertung darf nicht von der Serversprache abhängen. */
class MemInfoTest {
    @Test fun procMeminfo() {
        val raw = "MemTotal:        8000000 kB\nMemFree:          500000 kB\nMemAvailable:    6000000 kB\n"
        val (total, used) = MemInfo.parse(raw)!!
        assertEquals(8000000.0 * 1024, total, 0.1)
        assertEquals(2000000.0 * 1024, used, 0.1)
    }

    @Test fun germanFree() {
        val raw = "              gesamt       benutzt     frei\nSpeicher:  8000000000  2000000000  6000000000\nAuslager.:          0           0           0\n"
        assertEquals(25.0, MemInfo.percent(raw)!!, 0.01)
    }

    @Test fun englishFree() {
        assertNotNull(MemInfo.parse("               total        used\nMem:      100   40\n"))
    }

    @Test fun garbage() {
        assertNull(MemInfo.parse("nothing here"))
        assertNull(MemInfo.parse(""))
    }
}
