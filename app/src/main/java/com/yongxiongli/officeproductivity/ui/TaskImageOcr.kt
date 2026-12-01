package com.yongxiongli.officeproductivity.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text as MlKitText
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.Calendar
import kotlin.math.max

private data class OcrLine(val text: String, val box: Rect?)

private fun compactOcr(text: String): String = text.replace(Regex("[\\s　]+"), "")

private val chineseDatePattern = Regex("(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日?")

private fun parseChineseScheduleTime(text: String): String? {
    val source = compactOcr(text)
    val date = chineseDatePattern.find(source) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null

    val suffix = source.substring(date.range.last + 1)
    val clock = Regex("(上午|下午|晚上|中午|凌晨)?(\\d{1,2})(?:时|点|[:：])(\\d{1,2})?分?").find(suffix)
        ?: Regex("(上午|下午|晚上|中午|凌晨)?(\\d{1,2})点").find(suffix)
        ?: return null
    var hour = clock.groupValues[2].toIntOrNull() ?: return null
    val minute = clock.groupValues.getOrElse(3) { "" }.ifBlank { "0" }.toIntOrNull() ?: 0

    val period = clock.groupValues[1].ifBlank {
        source.substring(max(0, date.range.first - 20), date.range.last + 1) + suffix
    }
    when {
        Regex("下午|晚上").containsMatchIn(period) -> if (hour in 1..11) hour += 12
        "中午" in period -> if (hour in 1..10) hour += 12
        Regex("凌晨|上午").containsMatchIn(period) -> if (hour == 12) hour = 0
    }
    if (hour !in 0..23 || minute !in 0..59) return null

    return runCatching {
        Calendar.getInstance().apply {
            isLenient = false
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        "%04d-%02d-%02d %02d:%02d".format(year, month, day, hour, minute)
    }.getOrNull()
}

private fun extractScheduleOcrFields(result: MlKitText): String {
    val lines = result.textBlocks.flatMap { it.lines }
        .filter { it.text.isNotBlank() }
        .map { OcrLine(it.text.trim(), it.boundingBox) }
        .sortedWith(compareBy<OcrLine> { it.box?.top ?: Int.MAX_VALUE }.thenBy { it.box?.left ?: Int.MAX_VALUE })
    if (lines.isEmpty()) return ""

    val normalized = lines.map { compactOcr(it.text) }
    val fullText = normalized.joinToString("")
    val pageBottom = lines.mapNotNull { it.box?.bottom }.maxOrNull() ?: 0

    // Find the document heading above the first metadata row. This prevents OCR fragments
    // such as “时” or “地” from being mistaken for the title.
    val metadataLabels = listOf("时间", "时", "地点", "地点", "地", "调研参观人员", "广州台人员", "参观流程")
    val metadataTop = lines.indices
        .filter { index -> metadataLabels.any { label -> normalized[index].startsWith(label) } }
        .mapNotNull { index -> lines[index].box?.top }
        .minOrNull()
    val headingCandidates = lines.indices.filter { index ->
        val line = normalized[index]
        val top = lines[index].box?.top ?: Int.MAX_VALUE
        line.length >= 8 && chineseDatePattern.find(line) == null &&
            !Regex("^[0-9０-９]+[、.．:]?").containsMatchIn(line) &&
            (metadataTop?.let { top < it } ?: (pageBottom == 0 || top <= pageBottom * 0.32f))
    }
    val title = headingCandidates
        .map { lines[it].text.trim() }
        .firstOrNull { it.contains("接待安排") || it.contains("参观安排") || it.contains("日程") }
        ?: headingCandidates.map { lines[it].text.trim() }.maxByOrNull { it.length }
        ?: ""

    // Parse the time from the actual schedule date/time line; the first date in this format
    // is the visit date, while the office-signature date appears later in the document.
    val scheduleTime = parseChineseScheduleTime(fullText)

    // Extract the complete numbered itinerary after “参观流程”, stopping at “接待要求”.
    // Flattening OCR lines first handles layouts where the label and values are separate blocks.
    val processStart = fullText.indexOf("参观流程")
    val processContent = if (processStart >= 0) {
        val start = processStart + "参观流程".length
        val endMarkers = listOf("接待要求", "办公室意见", "落款")
            .mapNotNull { marker -> fullText.indexOf(marker, start).takeIf { it >= 0 } }
        val end = endMarkers.minOrNull() ?: fullText.length
        fullText.substring(start, end)
            .trimStart(':', '：', '、', '-', '—')
            .replace(Regex("(?=[1-9１-９一二三四五六七八九十]+[、.．])"), "\n")
            .trim()
    } else ""

    // This notice uses the issuing office as the responsible party in the footer.
    val footerOffice = lines.asReversed().asSequence()
        .map { compactOcr(it.text) }
        .firstOrNull { it == "办公室" || it.endsWith("办公室") }
    val handler = if (footerOffice != null) "办公室" else ""

    val fields = linkedMapOf<String, String>()
    if (title.isNotBlank()) fields["日程标题"] = title
    if (processContent.isNotBlank()) fields["日程内容"] = processContent
    scheduleTime?.let { fields["日程时间"] = it }
    if (handler.isNotBlank()) fields["负责人"] = handler
    return fields.entries.joinToString("\n") { (label, value) -> "$label：$value" }
}

@Composable
internal fun TaskImageOcrInput(onTextRecognized: (String) -> Unit) {
    val context = LocalContext.current
    var processing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val recognizer = remember { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    DisposableEffect(recognizer) { onDispose { recognizer.close() } }

    val recognizeImage: (Uri) -> Unit = { uri ->
        processing = true
        message = "正在识别图片文字…"
        runCatching { InputImage.fromFilePath(context, uri) }
            .onSuccess { image ->
                recognizer.process(image)
                    .addOnSuccessListener { result ->
                        processing = false
                        if (result.text.isBlank()) {
                            message = "没有识别到文字，请尝试更清晰的图片。"
                        } else {
                            val recognizedText = extractScheduleOcrFields(result)
                            if (recognizedText.isBlank()) {
                                message = "识别到了文字，但没有提取到日程字段。"
                            } else {
                                onTextRecognized(recognizedText)
                                message = "图片文字已识别并填入，可检查或修改字段。"
                            }
                        }
                    }
                    .addOnFailureListener {
                        processing = false
                        message = "图片识别失败，请换一张图片重试。"
                    }
            }
            .onFailure {
                processing = false
                message = "无法读取该图片，请重新选择或粘贴。"
            }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) recognizeImage(uri)
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(modifier = Modifier.weight(1f), enabled = !processing, onClick = { imagePicker.launch("image/*") }) {
            Text("选择图片识别")
        }
        OutlinedButton(modifier = Modifier.weight(1f), enabled = !processing, onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip: ClipData? = clipboard.primaryClip
            val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            val uri = item?.uri ?: item?.intent?.data
            if (uri == null || context.contentResolver.getType(uri)?.startsWith("image/") != true) {
                message = "剪贴板中没有可识别的图片。请先复制图片，或选择图片。"
            } else recognizeImage(uri)
        }) { Text("粘贴图片识别") }
    }
    if (message.isNotBlank()) Text(message)
}
