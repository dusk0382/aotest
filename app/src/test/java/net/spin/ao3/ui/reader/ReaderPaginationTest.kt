package net.spin.ao3.ui.reader

import androidx.compose.ui.graphics.Color
import net.spin.ao3.util.Line
import net.spin.ao3.util.LineKind
import net.spin.ao3.util.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * El pack mide páginas construidas uniendo fragmentos de fila precomputados
 * ([pageAnnotated]); deben ser idénticas a las de [linesToAnnotated] sobre el
 * subrango, o las páginas medidas no serían las páginas renderizadas
 * (invariante §3.1 de docs/READER_SCREEN.md).
 */
class ReaderPaginationTest {

    private val rows = listOf(
        Line(listOf(Segment("Chapter One")), LineKind.HEADING),
        Line(listOf(Segment("It was a dark night", italic = true)), paragraphStart = true, paragraphEnd = false),
        Line(listOf(Segment(" and stormy.")), paragraphStart = false, paragraphEnd = true),
        Line(listOf(Segment("quoted words")), LineKind.QUOTE),
        Line(listOf(Segment("item one")), LineKind.LIST),
        Line(listOf(Segment("")), LineKind.SEPARATOR),
        Line(listOf(Segment("code_sample()")), LineKind.CODE),
        Line(listOf(Segment("bold ", bold = true), Segment("link", link = true))),
    )

    private fun frags() = rows.map { linesToAnnotated(listOf(it), 18, Color.Black, Color.Black, Color.Black) }

    @Test
    fun `pageAnnotated es idéntico a linesToAnnotated en rangos parciales`() {
        val f = frags()
        for ((from, to) in listOf(0 to rows.size, 1 to 4, 2 to 3, 5 to rows.size, 0 to 1)) {
            val expected = linesToAnnotated(rows.subList(from, to), 18, Color.Black, Color.Black, Color.Black)
            val actual = pageAnnotated(rows, f, from, to)
            assertEquals("rango $from..$to texto", expected.text, actual.text)
            assertEquals("rango $from..$to spans", expected.spanStyles, actual.spanStyles)
        }
    }
}
