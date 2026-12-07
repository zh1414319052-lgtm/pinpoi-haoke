package io.github.fvasco.pinpoi.importer

import io.github.fvasco.pinpoi.model.Placemark
import io.github.fvasco.pinpoi.util.assertDebug
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.util.ArrayDeque

/**
 * Base XML importer with resilient UTF-8 decoding for malformed upstream XML files (e.g. UNESCO KML).
 *
 * @author Francesco Vasco
 */
abstract class AbstractXmlImporter : AbstractImporter() {
    protected val parser: XmlPullParser = XML_PULL_PARSER_FACTORY.newPullParser()
    protected var placemark: Placemark? = null
    protected var text: String = ""
    protected var namespace: String = ""
    protected var tag: String = DOCUMENT_TAG
    private val tagStack = ArrayDeque<Pair<String, String>>()

    @Throws(IOException::class)
    override fun importImpl(inputStream: InputStream) {
        try {
            val buffered = if (inputStream.markSupported()) inputStream else BufferedInputStream(inputStream)
            val charsetName = detectXmlEncoding(buffered)
            val charset = runCatching { java.nio.charset.Charset.forName(charsetName) }
                .getOrDefault(Charsets.UTF_8)
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            val reader = InputStreamReader(buffered, decoder)

            parser.setInput(reader)
            var eventType = parser.eventType
            tag = DOCUMENT_TAG
            handleStartTag()
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        tagStack.addLast(namespace to tag)
                        namespace = parser.namespace
                        tag = parser.name
                        text = ""
                        handleStartTag()
                    }

                    XmlPullParser.TEXT -> if (text.isEmpty()) text =
                        parser.text else text += parser.text

                    XmlPullParser.END_TAG -> {
                        handleEndTag()
                        val namespaceTag = tagStack.removeLast()
                        namespace = namespaceTag.first
                        tag = namespaceTag.second
                        text = ""
                    }
                }
                eventType = parser.next()
            }
            assertDebug(tag === DOCUMENT_TAG)
            assertDebug(placemark == null, placemark)
            assertDebug(text == "", text)
        } catch (e: XmlPullParserException) {
            throw IOException("Error reading XML file", e)
        }
    }

    private fun detectXmlEncoding(buffered: InputStream): String {
        buffered.mark(512)
        val probe = ByteArray(256)
        val len = buffered.read(probe)
        buffered.reset()
        if (len <= 0) return "UTF-8"
        if (len >= 2 && probe[0] == 0xFF.toByte() && probe[1] == 0xFE.toByte()) return "UTF-16LE"
        if (len >= 2 && probe[0] == 0xFE.toByte() && probe[1] == 0xFF.toByte()) return "UTF-16BE"
        val header = String(probe, 0, len, Charsets.ISO_8859_1)
        val match = ENCODING_REGEX.find(header)
        return match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() } ?: "UTF-8"
    }

    /**
     * Create a new placemark and saves old one
     */
    protected fun newPlacemark() {
        assertDebug(placemark == null, placemark)
        placemark = Placemark()
    }

    protected fun importPlacemark() {
        val p = checkNotNull(placemark) { "No placemark to import" }
        if (p.name.isNotBlank()) {
            importPlacemark(p)
        }
        placemark = null
    }

    /**
     * Check if current path match given tags, except current tag in [.tag]
     */
    protected fun checkCurrentPath(vararg tags: String): Boolean {
        if (tags.size != tagStack.size - 1) return false
        val iterator = tagStack.descendingIterator()
        for (i in tags.indices.reversed()) {
            if (tags[i] != iterator.next().second) return false
        }
        return true
    }

    /**
     * Handle a start tag
     */
    @Throws(IOException::class)
    protected abstract fun handleStartTag()

    /**
     * Handle a end tag, text is in [.text] attribute
     */
    @Throws(IOException::class)
    protected abstract fun handleEndTag()

    companion object {
        private const val DOCUMENT_TAG = "<XML>"
        private val ENCODING_REGEX =
            """<\?xml[^>]*encoding\s*=\s*["']([^"']+)["']""".toRegex(RegexOption.IGNORE_CASE)

        private val XML_PULL_PARSER_FACTORY: XmlPullParserFactory by lazy {
            XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = true
                isValidating = false
            }
        }
    }
}
