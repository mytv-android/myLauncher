package com.github.mytv.feature.harness

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal sealed interface HarnessMdBlock {
    data class Paragraph(val text: String) : HarnessMdBlock
    data class Heading(val level: Int, val text: String) : HarnessMdBlock
    data class Code(val language: String, val code: String) : HarnessMdBlock
    data class ListItem(val marker: String, val text: String, val depth: Int) : HarnessMdBlock
    data class Quote(val text: String) : HarnessMdBlock
    data object Rule : HarnessMdBlock
}

internal object HarnessMarkdown {
    private val heading = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val listItem = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$")
    private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val fence = Regex("^\\s*(```+|~~~+)\\s*([^\\s`]*)")

    fun parse(source: String): List<HarnessMdBlock> {
        val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = ArrayList<HarnessMdBlock>()
        val paragraph = StringBuilder()
        var index = 0

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks += HarnessMdBlock.Paragraph(paragraph.toString().trim())
                paragraph.clear()
            }
        }

        while (index < lines.size) {
            val line = lines[index]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                flushParagraph()
                index++
                continue
            }
            val fenceMatch = fence.find(line)
            if (fenceMatch != null) {
                flushParagraph()
                val marker = fenceMatch.groupValues[1].take(3)
                val language = fenceMatch.groupValues[2]
                val code = StringBuilder()
                index++
                while (index < lines.size && !lines[index].trimStart().startsWith(marker)) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[index])
                    index++
                }
                if (index < lines.size) index++
                blocks += HarnessMdBlock.Code(language, code.toString())
                continue
            }
            val headingMatch = heading.find(line)
            if (headingMatch != null) {
                flushParagraph()
                blocks += HarnessMdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2])
                index++
                continue
            }
            if (rule.matches(line)) {
                flushParagraph()
                blocks += HarnessMdBlock.Rule
                index++
                continue
            }
            if (trimmed.startsWith(">")) {
                flushParagraph()
                val quote = StringBuilder()
                while (index < lines.size && lines[index].trimStart().startsWith(">")) {
                    if (quote.isNotEmpty()) quote.append('\n')
                    quote.append(lines[index].trimStart().removePrefix(">").trimStart())
                    index++
                }
                blocks += HarnessMdBlock.Quote(quote.toString())
                continue
            }
            val itemMatch = listItem.find(line)
            if (itemMatch != null) {
                flushParagraph()
                val indent = itemMatch.groupValues[1].replace("\t", "  ").length
                val rawMarker = itemMatch.groupValues[2]
                val marker = if (rawMarker == "-" || rawMarker == "*" || rawMarker == "+") {
                    if (indent >= 2) "\u25E6" else "\u2022"
                } else {
                    rawMarker
                }
                blocks += HarnessMdBlock.ListItem(marker, itemMatch.groupValues[3], (indent / 2).coerceAtMost(4))
                index++
                continue
            }
            if (paragraph.isNotEmpty()) paragraph.append('\n')
            paragraph.append(trimmed)
            index++
        }
        flushParagraph()
        return blocks
    }

    fun inline(text: String): AnnotatedString = buildAnnotatedString { appendInline(text, 0) }

    private fun AnnotatedString.Builder.appendInline(text: String, depth: Int) {
        if (depth > 8) {
            append(text)
            return
        }
        var index = 0
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) {
                append(plain.toString())
                plain.clear()
            }
        }
        while (index < text.length) {
            val char = text[index]
            if (char == '\\' && index + 1 < text.length) {
                plain.append(text[index + 1])
                index += 2
                continue
            }
            if (char == '`') {
                val end = text.indexOf('`', index + 1)
                if (end > index) {
                    flush()
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = CodeSpanBackground, color = CodeSpanInk))
                    append(text.substring(index + 1, end))
                    pop()
                    index = end + 1
                    continue
                }
            }
            if ((char == '*' || char == '_') && index + 1 < text.length && text[index + 1] == char) {
                val marker = "$char$char"
                val end = text.indexOf(marker, index + 2)
                if (end > index + 1) {
                    flush()
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    appendInline(text.substring(index + 2, end), depth + 1)
                    pop()
                    index = end + 2
                    continue
                }
            }
            if (char == '*' || char == '_') {
                val end = text.indexOf(char, index + 1)
                if (end > index && end > index + 1 && !text[index + 1].isWhitespace()) {
                    flush()
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    appendInline(text.substring(index + 1, end), depth + 1)
                    pop()
                    index = end + 1
                    continue
                }
            }
            if (char == '~' && index + 1 < text.length && text[index + 1] == '~') {
                val end = text.indexOf("~~", index + 2)
                if (end > index + 1) {
                    flush()
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    appendInline(text.substring(index + 2, end), depth + 1)
                    pop()
                    index = end + 2
                    continue
                }
            }
            if (char == '[') {
                val labelEnd = text.indexOf("](", index + 1)
                if (labelEnd > index) {
                    val urlEnd = text.indexOf(')', labelEnd + 2)
                    if (urlEnd > labelEnd + 1) {
                        val label = text.substring(index + 1, labelEnd)
                        val url = text.substring(labelEnd + 2, urlEnd)
                        flush()
                        pushStyle(SpanStyle(color = HarnessLight, textDecoration = TextDecoration.Underline))
                        appendInline(label.ifEmpty { url }, depth + 1)
                        pop()
                        if (url.isNotEmpty() && url != label) {
                            append(" (")
                            pushStyle(SpanStyle(color = HarnessMuted))
                            append(url)
                            pop()
                            append(")")
                        }
                        index = urlEnd + 1
                        continue
                    }
                }
            }
            plain.append(char)
            index++
        }
        flush()
    }

    private val CodeSpanBackground = Color(0xFF111824)
    private val CodeSpanInk = Color(0xFFD6E2F5)
}

@Composable
internal fun HarnessMarkdownView(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { HarnessMarkdown.parse(text) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is HarnessMdBlock.Paragraph -> Text(
                    text = HarnessMarkdown.inline(block.text),
                    color = HarnessInk,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
                is HarnessMdBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 20.sp
                        2 -> 18.sp
                        3 -> 16.sp
                        else -> 15.sp
                    }
                    Text(
                        text = HarnessMarkdown.inline(block.text),
                        color = HarnessInk,
                        fontSize = size,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = size * 1.35f,
                    )
                }
                is HarnessMdBlock.Code -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF111824))
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = block.code,
                        color = Color(0xFFD6E2F5),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        softWrap = false,
                    )
                }
                is HarnessMdBlock.ListItem -> Row(
                    modifier = Modifier.padding(start = (block.depth * 12).dp),
                    verticalAlignment = androidx.compose.ui.Alignment.Top,
                ) {
                    Text(
                        text = block.marker,
                        color = HarnessMuted,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        modifier = Modifier.widthIn(min = 18.dp),
                    )
                    Text(
                        text = HarnessMarkdown.inline(block.text),
                        color = HarnessInk,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                is HarnessMdBlock.Quote -> Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                    verticalAlignment = androidx.compose.ui.Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(HarnessMuted),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = HarnessMarkdown.inline(block.text),
                        color = HarnessMuted,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                }
                HarnessMdBlock.Rule -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .height(1.dp)
                        .background(Color(0xFF39475E)),
                )
            }
        }
    }
}
