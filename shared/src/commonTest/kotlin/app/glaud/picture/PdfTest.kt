package app.glaud.picture

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfTest {
    private val latin = Charsets.ISO_8859_1
    private fun place(width: Int, height: Int = 1) =
        "<</Type /XObject\n/Subtype /Image\n/Width $width\n/Height $height\n/ColorSpace /DeviceRGB\n/BitsPerComponent 8\n/Filter /FlateDecode\n/Length 3>> stream\nabc\nendstream"

    /** Like the ones from Android, where the parts are not in the order of their numbers. */
    private fun pdf(vararg parts: String): String {
        val pdf = StringBuilder("%PDF-1.4\n%\u00d3\u00eb\u00e9\u00e1\n")
        val starts = IntArray(parts.size)
        for (index in parts.indices.sortedBy { (it + 2) % parts.size }) {
            starts[index] = pdf.length
            pdf.append("${index + 1} 0 obj\n${parts[index]}\nendobj\n")
        }
        val tableAt = pdf.length
        pdf.append("xref\n0 ${parts.size + 1}\n0000000000 65535 f \n")
        for (start in starts) pdf.append("${"$start".padStart(10, '0')} 00000 n \n")
        return pdf.append("trailer\n<</Size ${parts.size + 1}\n/Root 4 0 R\n/Info 1 0 R>>\nstartxref\n$tableAt\n%%EOF\n").toString()
    }

    /** What each part of a PDF holds, found the way that programs do it. */
    private fun partsOf(pdf: String): List<String> {
        val table = pdf.substring(Regex("startxref\n(\\d+)\n%%EOF\n$").find(pdf)!!.groupValues[1].toInt())
        assertTrue(table.startsWith("xref\n0 "))
        assertTrue("/Root 4 0 R" in table)
        return Regex("(\\d{10}) 00000 n \n").findAll(table).toList().mapIndexed { index, found ->
            val part = pdf.substring(found.groupValues[1].toInt())
            assertTrue(part.startsWith("${index + 1} 0 obj\n"), "part ${index + 1} starts with ${part.take(20)}")
            part.substringAfter("\n").substringBefore("\nendobj\n")
        }
    }

    @Test
    fun putsEachPictureInItsPlace() {
        val jpegs = listOf(byteArrayOf(-1, -40, 0, 10, 13, -128, 127), "\nendstream\n of its own".encodeToByteArray())
        val before = pdf("<</Producer (Skia/PDF m148)>>", place(2), "text", "<</Type /Catalog>>", place(1), place(1, height = 9))
        assertEquals(6, partsOf(before).size)

        val out = ByteArrayOutputStream()
        assertTrue(putIntoPdf(before.toByteArray(latin), listOf(PdfPicture(1600, 1200, jpegs[0]), PdfPicture(900, 1600, jpegs[1])), out))
        val parts = partsOf(out.toString(latin))
        assertEquals(partsOf(before).filterIndexed { index, _ -> index != 1 && index != 4 }, parts.filterIndexed { index, _ -> index != 1 && index != 4 })
        for ((part, jpeg, size) in listOf(Triple(parts[4], jpegs[0], "/Width 1600 /Height 1200 "), Triple(parts[1], jpegs[1], "/Width 900 /Height 1600 "))) {
            assertTrue(size in part && "/Filter /DCTDecode /Length ${jpeg.size}>> stream\n" in part)
            assertContentEquals(jpeg, part.substringAfter(" stream\n").removeSuffix("\nendstream").toByteArray(latin))
        }
    }

    @Test
    fun leavesOtherPdfsAlone() {
        val picture = PdfPicture(4, 3, byteArrayOf(1))
        val good = pdf("<<>>", place(1), "text", "<</Type /Catalog>>")
        val out = ByteArrayOutputStream()
        for (other in listOf("", "no PDF", good.dropLast(9), good.replace("/Height 1\n", "/Height 2\n"), good.replace("xref\n0 5\n", "xref\n0 9\n"), pdf("<<>>", place(1), place(1), "<<>>"))) {
            assertFalse(putIntoPdf(other.toByteArray(latin), listOf(picture), out), other)
        }
        assertFalse(putIntoPdf(good.toByteArray(latin), listOf(picture, picture), out))
        assertEquals(0, out.size())
        assertTrue(putIntoPdf(good.toByteArray(latin), listOf(picture), out))
    }
}
