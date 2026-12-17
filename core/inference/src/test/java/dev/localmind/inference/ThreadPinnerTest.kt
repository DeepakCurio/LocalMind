package dev.localmind.inference

import org.junit.Assert.assertEquals
import org.junit.Test

class ThreadPinnerTest {

    @Test
    fun `cpu list spec is expanded`() {
        assertEquals(listOf(0, 1, 2, 3, 6, 7), ThreadPinner.parseCpuList("0-3,6-7"))
    }

    @Test
    fun `single core spec works`() {
        assertEquals(listOf(4), ThreadPinner.parseCpuList("4"))
    }

    @Test
    fun `garbage is ignored rather than throwing`() {
        assertEquals(emptyList<Int>(), ThreadPinner.parseCpuList("a-b,c"))
    }
}
