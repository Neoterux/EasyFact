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

package com.neoterux.easyfact.resources

import java.io.ByteArrayInputStream
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.SAXParseException

/**
 * The completeness gate every later `strings_<feature>.xml` must pass: a Spanish locale declaration, no blank
 * string, no name defined twice across the values files, and no `catalogue_` key outside `strings.xml`.
 *
 * `strings.xml` is the error catalogue's file and is read only for the duplicate check; it is never edited
 * by this gate, so `CatalogueStringsTest` keeps counting exactly what it counted.
 *
 * A plain JVM test, as `CatalogueStringsTest` is. The judgement is [problems], a pure function over bytes, so
 * the gate is proven to fail on synthetic input without touching the real files. Gradle runs `:app` unit
 * tests with the module directory as the working directory; the directory is asserted to exist, naming the
 * working directory, so a changed one fails loudly instead of passing vacuously.
 */
class SetupStringsTest {

    private val valuesDirectory = File("src/main/res/values")

    private fun realFiles(): Map<String, ByteArray> {
        assertTrue(
            "values directory not found at ${valuesDirectory.path} relative to the :app module directory " +
                "(working directory: ${File(".").absoluteFile.normalize().path})",
            valuesDirectory.isDirectory,
        )
        return valuesDirectory.listFiles { file -> file.isFile && isStringsFile(file.name) }
            .orEmpty()
            .associate { it.name to it.readBytes() }
    }

    private fun xml(attributes: String, body: String): ByteArray =
        "<resources$attributes>$body</resources>".toByteArray(Charsets.UTF_8)

    private val es = """ xmlns:tools="http://schemas.android.com/tools" tools:locale="es""""

    // --- The real files ----------------------------------------------------------------------------

    @Test
    fun everyRealStringsFileIsFoundAndPassesTheGate() {
        val files = realFiles()

        assertTrue("strings.xml missing from ${files.keys}", "strings.xml" in files)
        assertTrue("strings_setup.xml missing from ${files.keys}", "strings_setup.xml" in files)
        assertEquals(emptyList<String>(), problems(files))
    }

    @Test
    fun theBandStringKeepsItsEmDash() {
        val band = stringValues(realFiles().getValue("strings_setup.xml")).getValue("test_environment_band")

        assertTrue("missing the words in: $band", band.contains("MODO PRUEBAS"))
        assertTrue("missing the em dash (U+2014) in: $band", band.contains('—'))
    }

    // --- The checker, proven on synthetic input ----------------------------------------------------

    @Test
    fun aBlankStringIsReportedWithItsFileAndName() {
        val files = mapOf("strings_a.xml" to xml(es, """<string name="x">ok</string><string name="y">   </string>"""))

        assertEquals(listOf("BLANK strings_a.xml:y"), problems(files))
    }

    @Test
    fun anEmptyElementIsBlank() {
        val files = mapOf("strings_a.xml" to xml(es, """<string name="x"/>"""))

        assertEquals(listOf("BLANK strings_a.xml:x"), problems(files))
    }

    @Test
    fun aNameDefinedInTwoFilesIsReportedOnceEvenWhenOneIsStringsXml() {
        val files = mapOf(
            "strings.xml" to xml(es, """<string name="shared">a</string>"""),
            "strings_a.xml" to xml(es, """<string name="shared">b</string>"""),
            "strings_b.xml" to xml(es, """<string name="shared">c</string>"""),
        )

        assertEquals(listOf("DUPLICATE shared"), problems(files))
    }

    @Test
    fun aCatalogueKeyOutsideStringsXmlIsReported() {
        val files = mapOf(
            "strings.xml" to xml(es, """<string name="catalogue_ok">a</string>"""),
            "strings_a.xml" to xml(es, """<string name="catalogue_stray">b</string>"""),
        )

        assertEquals(listOf("CATALOGUE KEY OUTSIDE strings.xml catalogue_stray"), problems(files))
    }

    @Test
    fun aFeatureFileWithoutTheSpanishLocaleIsReported() {
        val files = mapOf(
            "strings_none.xml" to xml("", """<string name="a">x</string>"""),
            "strings_en.xml" to xml(""" xmlns:tools="http://schemas.android.com/tools" tools:locale="en"""", """<string name="b">x</string>"""),
        )

        assertEquals(
            listOf("""MISSING tools:locale="es" strings_en.xml""", """MISSING tools:locale="es" strings_none.xml"""),
            problems(files),
        )
    }

    @Test
    fun stringsXmlIsNotJudgedForLocaleBlankOrCatalogueKeys() {
        val files = mapOf("strings.xml" to xml("", """<string name="catalogue_a">   </string>"""))

        assertEquals(emptyList<String>(), problems(files))
    }

    @Test
    fun aCleanFeatureFilePasses() {
        val files = mapOf(
            "strings.xml" to xml(es, """<string name="app_name">x</string>"""),
            "strings_a.xml" to xml(es, """<string name="a">x</string><string name="b">y</string>"""),
        )

        assertEquals(emptyList<String>(), problems(files))
    }

    // --- Plurals -------------------------------------------------------------------------------------

    private fun plural(name: String, vararg items: Pair<String, String>): String =
        "<plurals name=\"$name\">" + items.joinToString("") { (quantity, text) -> "<item quantity=\"$quantity\">$text</item>" } + "</plurals>"

    private val completeDays = plural("days", "one" to "1 dia", "many" to "n dias", "other" to "n dias")

    @Test
    fun aBlankPluralItemIsReportedWithItsFileNameAndQuantity() {
        val body = plural("days", "one" to "1 dia", "many" to "   ", "other" to "n dias")

        assertEquals(listOf("BLANK strings_a.xml:days/many"), problems(mapOf("strings_a.xml" to xml(es, body))))
    }

    @Test
    fun aPluralNameDefinedTwiceIsReported() {
        val files = mapOf(
            "strings_a.xml" to xml(es, completeDays),
            "strings_b.xml" to xml(es, completeDays),
        )

        assertEquals(listOf("DUPLICATE plurals days"), problems(files))
    }

    @Test
    fun aPluralMissingASpanishQuantityIsReported() {
        val body = plural("days", "one" to "1 dia", "other" to "n dias")

        assertEquals(listOf("MISSING QUANTITY strings_a.xml:days/many"), problems(mapOf("strings_a.xml" to xml(es, body))))
    }

    @Test
    fun aStringAndAPluralMayShareAName() {
        val files = mapOf("strings_a.xml" to xml(es, """<string name="days">x</string>""" + completeDays))

        assertEquals(emptyList<String>(), problems(files))
    }

    @Test
    fun aCompletePluralPasses() {
        assertEquals(emptyList<String>(), problems(mapOf("strings_a.xml" to xml(es, completeDays))))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aDocumentTypeDeclarationIsRefused() {
        problems(mapOf("strings_a.xml" to """<!DOCTYPE resources [<!ENTITY e "x">]><resources/>""".toByteArray()))
    }
}

/** True for `strings.xml` and `strings_<feature>.xml`. */
internal fun isStringsFile(name: String): Boolean =
    name == "strings.xml" || (name.startsWith("strings_") && name.endsWith(".xml"))

/**
 * Every problem in [files] (file name to bytes), in a stable order: files by name, a file's own problems in
 * document order, then duplicate names in order of first appearance.
 *
 * `strings.xml` is read for the duplicate check only. Every other file must declare `tools:locale="es"` and
 * hold no blank string and no `catalogue_` key. `<plurals>` are judged after the strings (see [pluralProblems]).
 */
internal fun problems(files: Map<String, ByteArray>): List<String> {
    val found = mutableListOf<String>()
    val counts = LinkedHashMap<String, Int>()
    for (name in files.keys.sorted()) {
        val document = parse(files.getValue(name))
        val judged = name != "strings.xml"
        if (judged && document.documentElement.getAttribute("tools:locale") != "es") {
            found += """MISSING tools:locale="es" $name"""
        }
        val nodes = document.getElementsByTagName("string")
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as Element
            val stringName = element.getAttribute("name")
            counts[stringName] = (counts[stringName] ?: 0) + 1
            if (!judged) continue
            if (element.textContent.isBlank()) found += "BLANK $name:$stringName"
            if (stringName.startsWith("catalogue_")) found += "CATALOGUE KEY OUTSIDE strings.xml $stringName"
        }
    }
    for ((stringName, count) in counts) {
        if (count > 1) found += "DUPLICATE $stringName"
    }
    found += pluralProblems(files)
    return found
}

/** The quantities Spanish needs: CLDR gives it `one`, `many` and `other`, and Android lint asks for all three. */
private val SPANISH_QUANTITIES = listOf("one", "many", "other")

/**
 * Problems in `<plurals>` elements, which are a separate resource type from `<string>`: a blank item, a missing
 * Spanish quantity (feature files only), and a plural name defined twice anywhere. A plural may share a name with a
 * string. `strings.xml` is read for the duplicate check only, as for strings.
 */
private fun pluralProblems(files: Map<String, ByteArray>): List<String> {
    val found = mutableListOf<String>()
    val counts = LinkedHashMap<String, Int>()
    for (name in files.keys.sorted()) {
        val judged = name != "strings.xml"
        val plurals = parse(files.getValue(name)).getElementsByTagName("plurals")
        for (index in 0 until plurals.length) {
            val plural = plurals.item(index) as Element
            val pluralName = plural.getAttribute("name")
            counts[pluralName] = (counts[pluralName] ?: 0) + 1
            if (!judged) continue
            val quantities = mutableSetOf<String>()
            val items = plural.getElementsByTagName("item")
            for (itemIndex in 0 until items.length) {
                val item = items.item(itemIndex) as Element
                val quantity = item.getAttribute("quantity")
                quantities += quantity
                if (item.textContent.isBlank()) found += "BLANK $name:$pluralName/$quantity"
            }
            for (required in SPANISH_QUANTITIES) {
                if (required !in quantities) found += "MISSING QUANTITY $name:$pluralName/$required"
            }
        }
    }
    for ((pluralName, count) in counts) {
        if (count > 1) found += "DUPLICATE plurals $pluralName"
    }
    return found
}

/** Every `<string>` of [stringsXml] by name, with the text exactly as the parser decodes it. */
internal fun stringValues(stringsXml: ByteArray): Map<String, String> {
    val nodes = parse(stringsXml).getElementsByTagName("string")
    val result = LinkedHashMap<String, String>()
    for (index in 0 until nodes.length) {
        val element = nodes.item(index) as Element
        result[element.getAttribute("name")] = element.textContent
    }
    return result
}

/**
 * Parses [bytes] with the JDK's parser, which is not namespace-aware by default, so the locale attribute is
 * read by its literal name. A document type declaration is refused, which no resource file has.
 */
private fun parse(bytes: ByteArray): Document {
    val factory = DocumentBuilderFactory.newInstance()
    try {
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    } catch (e: SAXParseException) {
        throw IllegalArgumentException("not a parseable resource file: ${e.message}", e)
    }
}
