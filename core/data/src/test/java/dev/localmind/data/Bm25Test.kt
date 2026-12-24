package dev.localmind.data

import dev.localmind.data.db.ChunkEntity
import dev.localmind.data.memory.Bm25
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Bm25Test {

    private val chunks = listOf(
        ChunkEntity(id = 1, source = "gst.pdf", ordinal = 0, text = "GST return for Q1 turnover 42.6 lakh input credit"),
        ChunkEntity(id = 2, source = "notes.md", ordinal = 0, text = "meeting notes about the android app and llama.cpp build"),
        ChunkEntity(id = 3, source = "budget.csv", ordinal = 0, text = "budget rows for travel and software"),
    )

    @Test
    fun `the document containing the query term ranks first`() {
        val ranked = Bm25.rank("GST turnover", chunks, topK = 1)
        assertEquals("gst.pdf", ranked.single().source)
    }

    @Test
    fun `a query with no matching term returns nothing`() {
        assertTrue(Bm25.rank("photosynthesis", chunks).isEmpty())
    }

    @Test
    fun `stop words alone do not match everything`() {
        assertTrue(Bm25.rank("the and of", chunks).isEmpty())
    }
}
