package dev.lumia.lumichan

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class LumiMessagePart(
    val text: String,
    val language: String? = null,
)

private val fencedCodePattern = Regex("(?s)```([\\w+#.-]*)[ \\t]*\\n(.*?)```")
private val codeTokenPattern = Regex("""("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|//[^\n]*|#[^\n]*|\b(?:fun|val|var|class|object|interface|return|if|else|when|for|while|import|package|private|public|const|suspend|override|true|false|null|try|catch|throw|def|async|await|function|let|export|from|as|in|is|data|sealed)\b|\b\d+\b)""")

/** Renders fenced code as a dedicated, copyable code window instead of flattening it into chat text. */
@Composable
internal fun LumiRichMessageContent(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = Color(0xFF2E1B4A),
    codeSurface: Color = Color(0xFF171923),
) {
    val parts = remember(text) {
        val result = mutableListOf<LumiMessagePart>()
        var cursor = 0
        fencedCodePattern.findAll(text).forEach { match ->
            if (match.range.first > cursor) {
                result += LumiMessagePart(text.substring(cursor, match.range.first))
            }
            result += LumiMessagePart(
                text = match.groupValues[2].trimEnd(),
                language = match.groupValues[1].ifBlank { "code" },
            )
            cursor = match.range.last + 1
        }
        if (cursor < text.length) result += LumiMessagePart(text.substring(cursor))
        if (result.isEmpty()) result += LumiMessagePart(text)
        result
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        parts.forEach { part ->
            if (part.language == null) {
                if (part.text.isNotBlank()) {
                    Text(
                        text = part.text,
                        color = textColor,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            } else {
                LumiCodeWindow(
                    code = part.text,
                    language = part.language,
                    codeSurface = codeSurface,
                )
            }
        }
    }
}

@Composable
private fun LumiCodeWindow(
    code: String,
    language: String,
    codeSurface: Color,
) {
    val clipboard = LocalClipboardManager.current
    var expanded by remember(code) { mutableStateOf(false) }
    val lineCount = remember(code) { code.lines().size }
    val numberedCode = remember(code) {
        code.lines().mapIndexed { index, line ->
            "${(index + 1).toString().padStart(lineCount.toString().length, ' ')}  $line"
        }.joinToString("\n")
    }

    val highlightedCode = remember(numberedCode) { highlightCode(numberedCode) }

    Surface(
        color = codeSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = language.uppercase(),
                    color = Color(0xFFB7A8E8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(
                        onClick = { clipboard.setText(AnnotatedString(code)) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) { Text("Salin", color = Color(0xFFE4DDFB), fontSize = 11.sp) }
                    TextButton(
                        onClick = { expanded = true },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) { Text("Perbesar", color = Color(0xFFE4DDFB), fontSize = 11.sp) }
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .horizontalScroll(rememberScrollState())
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 2.dp),
            ) {
                Text(
                    text = highlightedCode,
                    color = Color(0xFFE6E8F0),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    softWrap = false,
                )
            }
        }
    }

    if (expanded) {
        Dialog(
            onDismissRequest = { expanded = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(color = codeSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxSize().padding(8.dp)) {
                Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("CODE WORKSPACE", color = Color(0xFF9D8CDA), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(language.uppercase(), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("$lineCount baris · ${code.length} karakter", color = Color(0xFF9AA0B2), fontSize = 11.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text("Salin", color = Color.White) }
                            TextButton(onClick = { expanded = false }) { Text("Tutup", color = Color(0xFFE4DDFB)) }
                        }
                    }
                    Surface(color = Color(0xFF202330), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState()).padding(14.dp)) {
                            Text(
                                text = highlightedCode,
                                color = Color(0xFFE6E8F0),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}


private fun highlightCode(source: String): AnnotatedString = buildAnnotatedString {
    val keywords = setOf(
        "fun", "val", "var", "class", "object", "interface", "return", "if", "else",
        "when", "for", "while", "import", "package", "private", "public", "const",
        "suspend", "override", "true", "false", "null", "try", "catch", "throw",
        "def", "async", "await", "function", "let", "export", "from", "as", "in",
        "is", "data", "sealed",
    )
    var cursor = 0
    codeTokenPattern.findAll(source).forEach { match ->
        append(source.substring(cursor, match.range.first))
        val token = match.value
        val color = when {
            token.startsWith("//") || token.startsWith("#") -> Color(0xFF8FBC8F)
            token.startsWith("\"") || token.startsWith("'") -> Color(0xFFE6B673)
            token.firstOrNull()?.isDigit() == true -> Color(0xFFB9A0F5)
            token in keywords -> Color(0xFF83B9F5)
            else -> Color(0xFFE6E8F0)
        }
        withStyle(SpanStyle(color = color, fontWeight = if (token in keywords) FontWeight.SemiBold else FontWeight.Normal)) {
            append(token)
        }
        cursor = match.range.last + 1
    }
    append(source.substring(cursor))
}
