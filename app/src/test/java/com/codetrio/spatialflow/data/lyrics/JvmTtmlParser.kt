package com.codetrio.spatialflow.data.lyrics

import org.xmlpull.v1.XmlPullParser
import java.io.Reader
import java.lang.reflect.Proxy
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader

/** Exercise the real TTML parser with the JDK XML reader, without android.util.Xml. */
internal fun parseForJvm(content: String?): LrcParser.ParsedLyrics {
    if (content != null && TtmlParser.isTtml(content)) {
        val lines = TtmlParser.parse(content, ::jvmXmlParser)
        return LrcParser.ParsedLyrics(lines, lines.any { it.startTimeMs > 0 || it.endTimeMs > 0 || it.words.isNotEmpty() })
    }
    return LrcParser.parseWithTiming(content)
}

internal fun jvmXmlParser(): XmlPullParser {
    var reader: XMLStreamReader? = null
    var event = XmlPullParser.START_DOCUMENT
    var depth = 0
    fun advance(): Int {
        val xml = requireNotNull(reader)
        if (event == XmlPullParser.END_TAG) depth--
        while (xml.hasNext()) {
            when (xml.next()) {
                XMLStreamConstants.START_ELEMENT -> { depth++; event = XmlPullParser.START_TAG; return event }
                XMLStreamConstants.END_ELEMENT -> { event = XmlPullParser.END_TAG; return event }
                XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                    event = XmlPullParser.TEXT
                    return event
                }
                XMLStreamConstants.END_DOCUMENT -> { event = XmlPullParser.END_DOCUMENT; return event }
            }
        }
        event = XmlPullParser.END_DOCUMENT
        return event
    }
    return Proxy.newProxyInstance(XmlPullParser::class.java.classLoader, arrayOf(XmlPullParser::class.java)) { _, method, args ->
        val xml = reader
        when (method.name) {
            "setFeature" -> null
            "setInput" -> {
                val factory = XMLInputFactory.newFactory()
                factory.setProperty(XMLInputFactory.SUPPORT_DTD, false)
                factory.setProperty("javax.xml.stream.isSupportingExternalEntities", false)
                reader = factory.createXMLStreamReader(args!![0] as Reader)
                event = XmlPullParser.START_DOCUMENT
                depth = 0
                null
            }
            "next" -> advance()
            "nextTag" -> {
                var next = advance()
                while (next == XmlPullParser.TEXT && reader!!.text.isBlank()) next = advance()
                check(next == XmlPullParser.START_TAG || next == XmlPullParser.END_TAG)
                next
            }
            "require" -> {
                check(event == args!![0] as Int)
                if (args[1] != null) check((xml!!.namespaceURI ?: "") == args[1])
                if (args[2] != null) check(xml!!.localName == args[2])
                null
            }
            "getEventType" -> event
            "getDepth" -> depth
            "getName" -> xml!!.localName
            "getPrefix" -> xml!!.prefix
            "getNamespace" -> xml!!.namespaceURI ?: ""
            "getText" -> xml!!.text
            "getNamespaceCount" -> xml!!.namespaceCount
            "getNamespaceUri" -> xml!!.getNamespaceURI(args!![0] as Int)
            "getAttributeCount" -> xml!!.attributeCount
            "getAttributeName" -> xml!!.getAttributeLocalName(args!![0] as Int)
            "getAttributeValue" -> if (args!!.size == 1) xml!!.getAttributeValue(args[0] as Int) else xml!!.getAttributeValue(args[0] as String?, args[1] as String)
            "getPositionDescription", "toString" -> "JDK XML pull parser"
            else -> error("Unexpected XmlPullParser operation: " + method.name)
        }
    } as XmlPullParser
}
