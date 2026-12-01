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
import kotlin.math.abs
import kotlin.math.max

private data class OcrLine(val text: String, val box: Rect?)
private data class LabeledOcrLine(val line: OcrLine, val field: String, val inlineValue: String)

private val scheduleFieldAliases = linkedMapOf(
    "负责人" to listOf("经办人", "负责人", "执行人"),
    "日程内容" to listOf("参观事由", "日程内容", "内容"),
    "日程时间" to listOf("参观时间", "日程时间", "时间"),
)
private val datePattern = Regex("(\\d{4})\\s*(?:年|[-/.])\\s*(\\d{1,2})\\s*(?:月|[-/.])\\s*(\\d{1,2})\\s*日?")
private val timePattern = Regex("(?:(上午|下午|中午|晚上|凌晨)\\s*)?(\\d{1,2})\\s*(?:[:：时点])\\s*(\\d{1,2})\\s*(?:分)?")
private val phonePattern = Regex("1[3-9]\\d{9}")
private val phoneLabelPattern = Regex("联系电话(?:号码|号)?|联系电话|电话|手机|联系方式")

private fun normalizeOcrDateTime(text: String): String? {
    val date = datePattern.find(text) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null
    val time = timePattern.find(text)
    var hour = time?.groupValues?.get(2)?.toIntOrNull() ?: 0
    val minute = time?.groupValues?.get(3)?.toIntOrNull() ?: 0
    if (hour !in 0..23 || minute !in 0..59) return null
    when (time?.groupValues?.get(1)) {
        "下午", "晚上" -> if (hour in 1..11) hour += 12
        "中午" -> if (hour in 1..10) hour += 12
        "凌晨", "上午" -> if (hour == 12) hour = 0
    }
    return "%04d-%02d-%02d %02d:%02d".format(year, month, day, hour, minute)
}

private fun extractScheduleOcrFields(result: MlKitText): String {
    val lines = result.textBlocks.flatMap { it.lines }
        .filter { it.text.isNotBlank() }
        .map { OcrLine(it.text.trim(), it.boundingBox) }
    if (lines.isEmpty()) return ""

    fun labeled(line: OcrLine): LabeledOcrLine? {
        val compact = line.text.replace(Regex("\\s+"), "")
        for ((target, aliases) in scheduleFieldAliases) {
            for (alias in aliases) {
                if (compact.startsWith(alias)) {
                    val value = compact.removePrefix(alias).trimStart(':', '：', '、', '-', '—')
                    return LabeledOcrLine(line, target, value.trim())
                }
            }
        }
        return null
    }

    val labeledLines = lines.mapNotNull(::labeled)
    val urgentFound = lines.any { Regex("加急|紧急|urgent", RegexOption.IGNORE_CASE).containsMatchIn(it.text) }
    val titleCandidates = lines.filter { line ->
        labeled(line) == null &&
            !Regex("加急|紧急|urgent", RegexOption.IGNORE_CASE).containsMatchIn(line.text) &&
            datePattern.find(line.text) == null
    }
    val heights = titleCandidates.mapNotNull { it.box?.height()?.takeIf { height -> height > 0 } }.sorted()
    val typicalHeight = heights.getOrNull(heights.size / 2) ?: 0
    val prominent = titleCandidates.filter { line ->
        val height = line.box?.height() ?: 0
        typicalHeight == 0 || height >= typicalHeight * 1.2
    }
    val titleLine = (prominent.ifEmpty { titleCandidates }).minByOrNull { it.box?.top ?: Int.MAX_VALUE }

    fun extractPhone(texts: List<String>): String? {
        val digitRuns = texts.map { it.replace(Regex("\\D"), "") }
        return digitRuns.firstNotNullOfOrNull { digits -> phonePattern.find(digits)?.value }
            ?: phonePattern.find(texts.joinToString(""))?.value
    }

    fun cleanPersonName(text: String): String {
        val beforePhoneLabel = phoneLabelPattern.find(text)?.let { text.substring(0, it.range.first) } ?: text
        val withoutPhone = beforePhoneLabel.replace(Regex("1[3-9]\\d{9}"), "")
        return withoutPhone.replace(Regex("[\\s:：,，;；]"), "").trim()
    }

    fun rightColumnValue(label: LabeledOcrLine): String {
        val labelBox = label.line.box
        if (label.field == "负责人" && label.inlineValue.isNotBlank()) {
            val phone = extractPhone(listOf(label.inlineValue))
            val name = cleanPersonName(label.inlineValue)
            if (name.isNotBlank()) return if (phone != null) "$name $phone" else name
            if (phone != null) return phone
        }
        if (label.field == "日程时间" && label.inlineValue.isNotBlank()) {
            normalizeOcrDateTime(label.inlineValue)?.let { return it }
        }
        if (label.field != "日程时间" && label.inlineValue.isNotBlank()) return label.inlineValue
        if (labelBox == null) return ""

        val rowCandidates = lines.asSequence()
            .filter { candidate -> candidate !== label.line && labeled(candidate) == null }
            .filter { candidate ->
                val box = candidate.box ?: return@filter false
                box.left >= labelBox.right &&
                    abs(box.centerY() - labelBox.centerY()) <= max(labelBox.height() * 2, box.height() * 2)
            }
            .sortedBy { it.box?.left ?: Int.MAX_VALUE }
            .toList()

        if (label.field == "日程时间") {
            for (candidate in rowCandidates) normalizeOcrDateTime(candidate.text)?.let { return it }
            val dateCandidate = rowCandidates.firstOrNull { datePattern.find(it.text) != null }
            if (dateCandidate != null) {
                val dateIndex = rowCandidates.indexOf(dateCandidate)
                val joined = rowCandidates.drop(dateIndex).take(4).joinToString(" ") { it.text }
                normalizeOcrDateTime(joined)?.let { return it }
                normalizeOcrDateTime(dateCandidate.text)?.let { return it }
            }
            lines.forEach { candidate -> normalizeOcrDateTime(candidate.text)?.let { return it } }
            return ""
        }

        if (label.field == "负责人") {
            // 联系电话 and its value are in a different table cell from 经办人/name.
            // Resolve each value from the text immediately to the right of its own label.
            val contactLabel = lines.firstOrNull { phoneLabelPattern.containsMatchIn(it.text) }
            val contactBox = contactLabel?.box
            val phoneCandidates = if (contactBox != null) {
                lines.filter { candidate ->
                    candidate !== contactLabel && candidate.box?.let { box ->
                        box.left >= contactBox.right &&
                            abs(box.centerY() - contactBox.centerY()) <= max(contactBox.height() * 2, box.height() * 2)
                    } == true
                }.sortedBy { it.box?.left ?: Int.MAX_VALUE }
            } else emptyList()
            val phone = extractPhone(phoneCandidates.map { it.text })
                ?: extractPhone(rowCandidates.filter { it !== contactLabel }.map { it.text })

            val personCandidates = rowCandidates.filter { candidate ->
                candidate !== contactLabel &&
                    candidate.box?.let { box -> contactBox == null || box.right <= contactBox.left } != false
            }
            val name = personCandidates.asSequence()
                .map { cleanPersonName(it.text) }
                .firstOrNull { it.isNotBlank() && it.any { char -> char.isLetter() } }
                ?: personCandidates.asSequence().map { cleanPersonName(it.text) }.firstOrNull { it.isNotBlank() }
                .orEmpty()
            return when {
                name.isNotBlank() && phone != null -> "$name $phone"
                name.isNotBlank() -> name
                phone != null -> phone
                else -> ""
            }
        }

        return rowCandidates.joinToString("") { it.text.trim() }.trim()
    }

    val extracted = linkedMapOf<String, String>()
    titleLine?.text?.trim()?.takeIf { it.isNotBlank() }?.let { extracted["日程标题"] = it }
    labeledLines.forEach { field ->
        val value = rightColumnValue(field)
        if (value.isNotBlank()) extracted[field.field] = value
    }
    if (urgentFound) extracted["加急"] = "是"
    return extracted.entries.joinToString("\n") { (label, value) -> "$label：$value" }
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
                                message = "识别到了文字，但没有提取到日程字段。请确认图片清晰，并包含大标题或字段标签。"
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
        OutlinedButton(
            modifier = Modifier.weight(1f), enabled = !processing,
            onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip: ClipData? = clipboard.primaryClip
                val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                val uri = item?.uri ?: item?.intent?.data
                if (uri == null || context.contentResolver.getType(uri)?.startsWith("image/") != true) {
                    message = "剪贴板中没有可识别的图片。请先复制图片，或选择图片。"
                } else recognizeImage(uri)
            },
        ) { Text("粘贴图片识别") }
    }
    if (message.isNotBlank()) Text(message)
}
