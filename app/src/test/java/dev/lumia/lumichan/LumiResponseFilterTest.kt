package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Test

class LumiResponseFilterTest {

    @Test
    fun removesMarkedReasoningAndKeepsFinalAnswer() {
        val filter = LumiResponseFilter()

        val visible = filter.append("<think>reasoning rahasia</think>Halo! Aku Lumi-chan.")

        assertEquals("Halo! Aku Lumi-chan.", visible + filter.finish())
    }

    @Test
    fun handlesMarkersSplitAcrossStreamingChunks() {
        val filter = LumiResponseFilter()
        val visible = buildString {
            append(filter.append("Hai. <thi"))
            append(filter.append("nk>proses "))
            append(filter.append("internal</thi"))
            append(filter.append("nk> Jawaban akhir."))
            append(filter.finish())
        }

        assertEquals("Hai.  Jawaban akhir.", visible)
    }

    @Test
    fun discardsUnterminatedReasoningAtEndOfGeneration() {
        val filter = LumiResponseFilter()

        val visible = filter.append("Jawaban awal. <think>reasoning yang belum selesai")

        assertEquals("Jawaban awal. ", visible + filter.finish())
    }

    @Test
    fun removesLeadingThinkingProcessSectionAndKeepsFinalAnswer() {
        val filter = LumiResponseFilter()
        val visible = buildString {
            append(filter.append("Thinking Pro"))
            append(filter.append("cess: reasoning panjang"))
            append(filter.append("Final An"))
            append(filter.append("swer: Halo, aku Lumi!"))
            append(filter.finish())
        }

        assertEquals(" Halo, aku Lumi!", visible)
    }

    @Test
    fun doesNotSuppressAnOrdinarySentenceBeginningWithThinking() {
        val text = "Thinking about this, I would choose option A."

        assertEquals(text, LumiResponseFilter.sanitizeComplete(text))
    }

    @Test
    fun preservesOrdinaryWordsAboutThinkingAndAnalysis() {
        val text = "Aku sedang berpikir tentang analisis ini."

        assertEquals(text, LumiResponseFilter.sanitizeComplete(text))
    }

    @Test
    fun sanitizesStoredMessagesWithMarkedReasoning() {
        assertEquals(
            "Halo!",
            LumiResponseFilter.sanitizeComplete("<think>private notes</think>Halo!"),
        )
    }

    @Test
    fun preservesThinkingHeaderMentionAfterVisibleOutputStarts() {
        val filter = LumiResponseFilter()
        val visible = buildString {
            append(filter.append("Contoh teks biasa. Thinking Process: tetap tampil"))
            append(filter.finish())
        }

        assertEquals("Contoh teks biasa. Thinking Process: tetap tampil", visible)
    }
}
