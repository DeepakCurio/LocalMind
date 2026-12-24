package dev.localmind.tools.text

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Turns bytes into text the model can read.
 *
 * Binary files are refused rather than dumped as mojibake: a 4B model given
 * 200 KB of replacement characters will hallucinate a summary of them, and the
 * user will believe it.
 */
class TextExtract(private val context: Context) {

    private val initialised = AtomicBoolean(false)

    data class Extraction(val text: String, val kind: Kind, val note: String? = null)

    enum class Kind { TEXT, PDF, BINARY }

    fun extract(bytes: ByteArray, name: String, mimeType: String?): Extraction {
        val looksPdf = name.endsWith(".pdf", true) || mimeType == "application/pdf" ||
            (bytes.size > 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte())

        if (looksPdf) return extractPdf(bytes, name)

        val sample = bytes.take(4096)
        val binary = sample.any { it == 0.toByte() } ||
            sample.count { it.toInt() in 0..8 } > sample.size / 20
        if (binary) {
            return Extraction(
                text = "",
                kind = Kind.BINARY,
                note = "$name looks like a binary file (${bytes.size / 1024} KB). Not shown to the model.",
            )
        }

        val text = String(bytes, Charsets.UTF_8)
        return Extraction(text = text, kind = Kind.TEXT)
    }

    private fun extractPdf(bytes: ByteArray, name: String): Extraction {
        if (!initialised.getAndSet(true)) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
        return runCatching {
            PDDocument.load(bytes).use { document ->
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                    startPage = 1
                    endPage = minOf(document.numberOfPages, 60)
                }
                val text = stripper.getText(document).trim()
                Extraction(
                    text = text,
                    kind = Kind.PDF,
                    note = if (document.numberOfPages > 60) {
                        "First 60 of ${document.numberOfPages} pages."
                    } else {
                        null
                    },
                )
            }
        }.getOrElse {
            Extraction("", Kind.BINARY, "Could not read $name as a PDF: ${it.message}")
        }
    }

    fun toBytes(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(text.toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }
}
