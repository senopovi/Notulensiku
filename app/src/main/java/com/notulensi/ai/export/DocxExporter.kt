package com.notulensi.ai.export

import com.notulensi.ai.data.Notulensi
import com.notulensi.ai.data.NotulensiRepository
import com.notulensi.ai.data.Segment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.io.OutputStream

enum class ExportScope(val label: String) {
    TRANSCRIPT("Transkrip saja"), SUMMARY("Rangkuman saja"), BOTH("Gabungan keduanya")
}

enum class ExportFormat(val label: String, val ext: String, val mime: String) {
    DOCX("Word (.docx)", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    TXT("Teks (.txt)", "txt", "text/plain")
}

/** Model dokumen sederhana yang dipakai bersama oleh generator DOCX dan TXT. Teks mendukung **tebal**. */
sealed interface Block {
    data class Title(val text: String) : Block
    data class Heading(val text: String) : Block
    data class Para(val text: String) : Block
    data class Bullet(val text: String) : Block
}

object DocumentBuilder {

    fun build(n: Notulensi, segments: List<Segment>, scope: ExportScope): List<Block> {
        val blocks = mutableListOf<Block>()
        blocks += Block.Title(n.title)
        val date = SimpleDateFormat("EEEE, d MMMM yyyy HH:mm", Locale("id", "ID")).format(Date(n.createdAt))
        blocks += Block.Para("**Tanggal:** $date  |  **Durasi:** ${NotulensiRepository.formatTime(n.durationMs)}")

        if (scope != ExportScope.TRANSCRIPT) {
            if (n.summary.isBlank()) {
                if (scope == ExportScope.SUMMARY) blocks += Block.Para("Rangkuman belum dibuat.")
            } else {
                blocks += parseMarkdownLite(n.summary)
            }
        }
        if (scope != ExportScope.SUMMARY) {
            blocks += Block.Heading("Transkrip")
            if (segments.isEmpty()) blocks += Block.Para("Transkrip belum tersedia.")
            segments.forEach {
                val who = it.speaker?.let { s -> " $s:" }.orEmpty()
                blocks += Block.Para("**[${NotulensiRepository.formatTime(it.startMs)}]$who** ${it.text}")
            }
        }
        return blocks
    }

    /** Parser ringan: "# / ## / ###" = heading, "- / * / •" = bullet, selain itu paragraf. */
    fun parseMarkdownLite(md: String): List<Block> = md.lines().mapNotNull { raw ->
        val line = raw.trim()
        when {
            line.isEmpty() -> null
            line.startsWith("#") -> Block.Heading(line.trimStart('#').trim().replace("**", ""))
            line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") -> Block.Bullet(line.drop(2).trim())
            else -> Block.Para(line)
        }
    }
}

object TxtExporter {
    fun render(blocks: List<Block>): String = buildString {
        fun plain(t: String) = t.replace("**", "")
        blocks.forEach { b ->
            when (b) {
                is Block.Title -> append(plain(b.text).uppercase()).append("\n").append("=".repeat(plain(b.text).length.coerceAtMost(60))).append("\n\n")
                is Block.Heading -> append("\n").append(plain(b.text).uppercase()).append("\n").append("-".repeat(plain(b.text).length.coerceAtMost(60))).append("\n")
                is Block.Para -> append(plain(b.text)).append("\n")
                is Block.Bullet -> append("• ").append(plain(b.text)).append("\n")
            }
        }
    }.trim() + "\n"
}

/** Generator .docx murni (OpenXML di dalam ZIP) tanpa library eksternal. */
object DocxExporter {

    fun write(blocks: List<Block>, out: OutputStream) {
        ZipOutputStream(out.buffered()).use { zip ->
            fun entry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry("[Content_Types].xml", CONTENT_TYPES)
            entry("_rels/.rels", ROOT_RELS)
            entry("word/document.xml", documentXml(blocks))
            entry("word/styles.xml", STYLES)
            entry("word/numbering.xml", NUMBERING)
            entry("word/_rels/document.xml.rels", DOC_RELS)
        }
    }

    private fun documentXml(blocks: List<Block>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
        blocks.forEach { b ->
            when (b) {
                is Block.Title -> paragraph("Title", false, b.text)
                is Block.Heading -> paragraph("Heading1", false, b.text)
                is Block.Para -> paragraph(null, false, b.text)
                is Block.Bullet -> paragraph("ListParagraph", true, b.text)
            }
        }
        append("""<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1417" w:right="1417" w:bottom="1417" w:left="1417" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr>""")
        append("</w:body></w:document>")
    }

    private fun StringBuilder.paragraph(style: String?, bullet: Boolean, text: String) {
        append("<w:p><w:pPr>")
        if (style != null) append("""<w:pStyle w:val="$style"/>""")
        if (bullet) append("""<w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr>""")
        append("</w:pPr>")
        // Tanda ** menukar status tebal; indeks ganjil = tebal.
        text.split("**").forEachIndexed { i, part ->
            if (part.isEmpty()) return@forEachIndexed
            append("<w:r>")
            if (i % 2 == 1) append("<w:rPr><w:b/></w:rPr>")
            append("""<w:t xml:space="preserve">""").append(escape(part)).append("</w:t></w:r>")
        }
        append("</w:p>")
    }

    private fun escape(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c.code < 0x20 && c != '\t' -> sb.append(' ') // karakter kontrol tidak valid di XML 1.0
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private const val CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/></Types>"""

    private const val ROOT_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""

    private const val DOC_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/></Relationships>"""

    private const val STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Calibri" w:cs="Calibri"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="id-ID"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style><w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:spacing w:after="200"/></w:pPr><w:rPr><w:b/><w:color w:val="1F3864"/><w:sz w:val="40"/><w:szCs w:val="40"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="320" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:color w:val="1F3864"/><w:sz w:val="30"/><w:szCs w:val="30"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/><w:basedOn w:val="Normal"/><w:qFormat/><w:pPr><w:spacing w:after="60"/><w:ind w:left="720"/></w:pPr></w:style></w:styles>"""

    private const val NUMBERING = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:numbering xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:abstractNum w:abstractNumId="0"><w:multiLevelType w:val="hybridMultilevel"/><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="bullet"/><w:lvlText w:val="•"/><w:lvlJc w:val="left"/><w:pPr><w:ind w:left="720" w:hanging="360"/></w:pPr><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:hint="default"/></w:rPr></w:lvl></w:abstractNum><w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num></w:numbering>"""
}
