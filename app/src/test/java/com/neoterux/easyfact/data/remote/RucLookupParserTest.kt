/*
 * Copyright (C) 2026 the EasyFact contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.neoterux.easyfact.data.remote

import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The lookup body parser: record selection, the three "no value" shapes, and the bounds that keep an
 * untrusted body from exhausting memory or the stack (CUST-03, CUST-04, T-05-11). Every value is synthetic.
 */
class RucLookupParserTest {

    private val ruc = SyntheticIdNumbers.privateRuc(3)
    private val otherRuc = SyntheticIdNumbers.privateRuc(4)

    private fun parse(body: String, queried: String = ruc) = RucLookupParser.parse(body.toByteArray(Charsets.UTF_8), queried)

    private fun element(number: String, name: String = "TEST TAXPAYER S.A.") =
        """{"numeroRuc":"$number","razonSocial":"$name","estadoContribuyenteRuc":"ACTIVO",""" +
            """"contribuyenteFantasma":"NO","transaccionesInexistente":"NO"}"""

    private fun failed(reason: LookupFailure) = LookupResult.Failed(reason)

    private fun foundRecord(result: LookupResult): RucRecord = (result as LookupResult.Found).record

    @Test
    fun anEmptyArrayIsNotFound() {
        assertEquals(failed(LookupFailure.NOT_FOUND), parse("[]"))
    }

    @Test
    fun theElementWhoseRucEqualsTheQueryIsSelectedAmongSeveral() {
        val result = parse("[${element(otherRuc, "FIRST S.A.")},${element(ruc, "SECOND S.A.")}]")

        assertEquals("SECOND S.A.", foundRecord(result).legalName)
    }

    @Test
    fun aSingleElementWithAnotherRucIsNotFound() {
        assertEquals(failed(LookupFailure.NOT_FOUND), parse("[${element(otherRuc)}]"))
    }

    @Test
    fun aRucThatOnlyContainsTheQueryIsNotAMatch() {
        assertEquals(failed(LookupFailure.NOT_FOUND), parse("[${element(ruc + "0")}]"))
    }

    @Test
    fun anObjectAtTheTopLevelIsAnUnexpectedBody() {
        assertEquals(failed(LookupFailure.UNEXPECTED_BODY), parse("""{"a":1}"""))
    }

    @Test
    fun textThatIsNotJsonIsAnUnexpectedBody() {
        assertEquals(failed(LookupFailure.UNEXPECTED_BODY), parse("not json"))
    }

    @Test
    fun anHtmlPageIsAnUnexpectedBody() {
        assertEquals(failed(LookupFailure.UNEXPECTED_BODY), parse("<html><body>maintenance</body></html>"))
    }

    @Test
    fun seventeenNestedArraysAreRefusedBeforeTheParse() {
        val deep = "[".repeat(RucLookupParser.MAX_DEPTH + 1) + "]".repeat(RucLookupParser.MAX_DEPTH + 1)

        assertEquals(failed(LookupFailure.UNEXPECTED_BODY), parse(deep))
    }

    @Test
    fun sixteenNestedArraysStillParse() {
        val allowed = "[".repeat(RucLookupParser.MAX_DEPTH) + "]".repeat(RucLookupParser.MAX_DEPTH)

        assertEquals(failed(LookupFailure.NOT_FOUND), parse(allowed))
    }

    @Test
    fun aVeryDeepDocumentDoesNotOverflowTheStack() {
        val deep = "[".repeat(100_000)

        assertEquals(failed(LookupFailure.UNEXPECTED_BODY), parse(deep))
    }

    @Test
    fun bracketsInsideAStringDoNotCountAsNesting() {
        val name = "[".repeat(RucLookupParser.MAX_DEPTH * 3) + "\\\"" + "]".repeat(RucLookupParser.MAX_DEPTH * 3)

        val result = parse("[${element(ruc, name)}]")

        assertEquals(name.replace("\\\"", "\""), foundRecord(result).legalName)
    }

    @Test
    fun aBodyOverTheCapIsAnUnexpectedBody() {
        val body = ByteArray(RucLookupParser.MAX_BODY_BYTES + 1) { ' '.code.toByte() }

        assertEquals(failed(LookupFailure.UNEXPECTED_BODY), RucLookupParser.parse(body, ruc))
    }

    @Test
    fun aBodyExactlyAtTheCapIsStillRead() {
        val json = "[${element(ruc)}]"
        val body = json.toByteArray(Charsets.UTF_8) + ByteArray(RucLookupParser.MAX_BODY_BYTES - json.length) { ' '.code.toByte() }

        assertEquals(RucLookupParser.MAX_BODY_BYTES, body.size)
        assertEquals("TEST TAXPAYER S.A.", foundRecord(RucLookupParser.parse(body, ruc)).legalName)
    }

    @Test
    fun invalidUtf8IsAnUnexpectedBody() {
        val prefix = "[{\"numeroRuc\":\"$ruc\",\"razonSocial\":\"".toByteArray(Charsets.UTF_8)
        val body = prefix + byteArrayOf(0xC3.toByte(), 0x28) + "\"}]".toByteArray(Charsets.UTF_8)

        assertEquals(failed(LookupFailure.UNEXPECTED_BODY), RucLookupParser.parse(body, ruc))
    }

    @Test
    fun aBlankNameIsReadAsAbsent() {
        assertEquals(null, foundRecord(parse("[${element(ruc, "  ")}]")).legalName)
    }

    @Test
    fun anEmptyStringJsonNullAndAnAbsentFieldAreTheSameAbsence() {
        val body = """[{"numeroRuc":"$ruc","razonSocial":"","estadoContribuyenteRuc":null}]"""

        val record = foundRecord(parse(body))

        assertEquals(RucRecord(ruc, null, null, null, null), record)
    }

    @Test
    fun aBooleanOrNumericFlagIsReadAsAnomalous() {
        val body = """[{"numeroRuc":"$ruc","contribuyenteFantasma":true,"transaccionesInexistente":0}]"""

        val record = foundRecord(parse(body))

        assertEquals(TaxpayerWarnings.ANOMALOUS_FLAG, record.ghostFlag)
        assertEquals(TaxpayerWarnings.ANOMALOUS_FLAG, record.nonexistentTransactionsFlag)
    }

    @Test
    fun aStatusIsTrimmedAndOtherwiseVerbatim() {
        val body = """[{"numeroRuc":"$ruc","estadoContribuyenteRuc":" SUSPENDIDO "}]"""

        assertEquals("SUSPENDIDO", foundRecord(parse(body)).taxpayerStatus)
    }

    @Test
    fun aNestedObjectWhereAScalarIsExpectedIsReadAsAbsent() {
        val body = """[{"numeroRuc":"$ruc","razonSocial":{"x":1},"estadoContribuyenteRuc":["ACTIVO"]}]"""

        assertEquals(RucRecord(ruc, null, null, null, null), foundRecord(parse(body)))
    }

    @Test
    fun elementsThatAreNotObjectsAreSkipped() {
        val result = parse("""[1,"x",null,[],${element(ruc)}]""")

        assertEquals("TEST TAXPAYER S.A.", foundRecord(result).legalName)
    }

    @Test
    fun aNullRucIsNeverAMatch() {
        assertEquals(failed(LookupFailure.NOT_FOUND), parse("""[{"numeroRuc":null}]"""))
    }

    @Test
    fun aBidiLadenOversizedStatusIsCleanedAndCappedAtTheParseBoundary() {
        val status = "\u202E" + "X".repeat(10_000)
        val body = """[{"numeroRuc":"$ruc","estadoContribuyenteRuc":"$status",""" +
            """"contribuyenteFantasma":"N\u0007O","transaccionesInexistente":"\u200BNO"}]"""

        val record = foundRecord(parse(body))

        assertEquals("X".repeat(200), record.taxpayerStatus)
        assertEquals(TaxpayerWarnings.ANOMALOUS_FLAG, record.ghostFlag)
        assertEquals(TaxpayerWarnings.ANOMALOUS_FLAG, record.nonexistentTransactionsFlag)
    }

    @Test
    fun aFlagWithAControlCharacterInsideProducesAWarning() {
        val body = """[{"numeroRuc":"$ruc","contribuyenteFantasma":"N\u0007O","transaccionesInexistente":"NO"}]"""

        val record = foundRecord(parse(body))

        assertEquals(
            listOf(TaxpayerWarning.Ghost),
            TaxpayerWarnings.warningsFor(null, record.ghostFlag, record.nonexistentTransactionsFlag),
        )
    }

    @Test
    fun aFlagOfOnlyANonBreakingSpaceProducesAWarning() {
        val body = """[{"numeroRuc":"$ruc","contribuyenteFantasma":"\u00A0","transaccionesInexistente":" NO "}]"""

        val record = foundRecord(parse(body))

        assertEquals(TaxpayerWarnings.ANOMALOUS_FLAG, record.ghostFlag)
        assertEquals("NO", record.nonexistentTransactionsFlag)
    }
}
