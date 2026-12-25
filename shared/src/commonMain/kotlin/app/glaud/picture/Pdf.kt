package app.glaud.picture

import java.io.File
import java.io.OutputStream

/** A picture the way it goes into a PDF. */
class PdfPicture(val width: Int, val height: Int, val jpeg: ByteArray)

/** Null if the picture cannot be read. */
fun readForPdf(file: File): PdfPicture? = decodePicture(file.readBytes(), 1600)?.let { PdfPicture(it.width, it.height, it.intoJpeg()) }

/**
 * Swaps the pictures in a PDF for JPEGs. Android itself stores every pixel of them, which makes the file ten times as
 * large. In [pdf], a picture that is one point high and n points wide keeps the place of the nth of [pictures].
 *
 * Returns false without writing anything if [pdf] is not built the way Android does it today.
 */
fun putIntoPdf(pdf: ByteArray, pictures: List<PdfPicture>, target: OutputStream): Boolean {
    val text = String(pdf, Charsets.ISO_8859_1) // one character for each byte
    // The end of a PDF says where its table is, and the table where each of its parts starts.
    val tableAt = Regex("startxref\n(\\d{1,9})\n%%EOF\n?$").find(text)?.groupValues?.get(1)?.toInt() ?: return false
    if (tableAt >= text.length) return false
    val table = text.substring(tableAt)
    val starts = Regex("(\\d{10}) 00000 n").findAll(table).map { it.groupValues[1].toInt() }.toList()
    if (!table.startsWith("xref\n0 ${starts.size + 1}\n") || starts.any { it >= tableAt }) return false
    val numbers = starts.map { PLACE.matchAt(text, it)?.groupValues?.get(1)?.toInt() }
    if (numbers.filterNotNull().sorted() != List(pictures.size) { it + 1 }) return false

    var at = 0
    fun write(bytes: ByteArray, from: Int = 0, to: Int = bytes.size) {
        target.write(bytes, from, to - from)
        at += to - from
    }

    val order = starts.indices.sortedBy { starts[it] }
    val newStarts = IntArray(starts.size)
    write(pdf, 0, starts[order.first()])
    order.forEachIndexed { index, part ->
        newStarts[part] = at
        val picture = numbers[part]?.let { pictures[it - 1] }
        if (picture == null) {
            write(pdf, starts[part], order.getOrNull(index + 1)?.let { starts[it] } ?: tableAt)
        } else {
            val about = "/Width ${picture.width} /Height ${picture.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode"
            write("${part + 1} 0 obj\n<</Type /XObject /Subtype /Image $about /Length ${picture.jpeg.size}>> stream\n".encodeToByteArray())
            write(picture.jpeg)
            write("\nendstream\nendobj\n".encodeToByteArray())
        }
    }
    val newTable = newStarts.joinToString("", "xref\n0 ${starts.size + 1}\n0000000000 65535 f \n") { "${"$it".padStart(10, '0')} 00000 n \n" }
    val end = table.substring(table.lastIndexOf("trailer"), table.lastIndexOf("startxref"))
    target.write("$newTable${end}startxref\n$at\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
    return true
}

private val PLACE = Regex("\\d+ 0 obj\n<</Type /XObject\n/Subtype /Image\n/Width (\\d{1,6})\n/Height 1\n")
