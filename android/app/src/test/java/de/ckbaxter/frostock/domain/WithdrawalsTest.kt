package de.ckbaxter.frostock.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class WithdrawalsTest {
    private val withdrawals = Withdrawals()

    @Test
    fun mehrmaligesEntnehmenErgibtEineFrage() {
        withdrawals.changed("Erbsen", -1)
        withdrawals.changed("Erbsen", -1)
        assertEquals(listOf(Withdrawal("Erbsen", 2)), withdrawals.drain())
        assertEquals(emptyList<Withdrawal>(), withdrawals.drain())
    }

    @Test
    fun zurueckgebuchtEntfaelltDieFrage() {
        withdrawals.changed("Erbsen", -1)
        withdrawals.changed("Erbsen", 1)
        assertEquals(emptyList<Withdrawal>(), withdrawals.drain())
    }

    @Test
    fun vorherHinzugefuegtZaehltNicht() {
        withdrawals.changed("Erbsen", 2)
        withdrawals.changed("Erbsen", -1)
        assertEquals("1 Packung entnommen", withdrawals.drain().single().summary)
    }

    @Test
    fun geloeschtFragtAuchOhnePackungen() {
        withdrawals.deleted("Erbsen")
        withdrawals.changed("Erbsen", 1)
        assertEquals("gelöscht", withdrawals.drain().single().summary)
    }
}
