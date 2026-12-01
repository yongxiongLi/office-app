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
import kotlin.math.abs
import kotlin.math.max

private data class OcrLine(val text: String, val box: Rect?)
private data class LabeledOcrLine(val line: OcrLine, val field: String, val inlineValue: String)

private val scheduleFieldAliases = linkedMapOf(
    "负责人姓名" to listOf("负责人姓名", "负责人", "经办人", "执行人", "落款"),
    "联系电话" to listOf("联系电话", "联系电话号码", "联系电话号", "联系手机", "电话", "手机"),
    "日程内容" to listOf("参观流程", "参观事由", "日程内容", "内容"),
    "日程时间" to listOf("参观时间", "日程时间", "时间"),
)

private val datePattern = Regex("(\\d{4})\\s*(?:年|[-/.])\\s*(\\d{1,2})\\s*(?:月|[-/.])\\s*(\\d{1,2})\\s*日?")
private val clockPattern = Regex("(\\d{1,2})\\s*(?:[:：时点])\\s*(\\d{1,2})\\s*(?:分)?")
private val phonePattern = Regex("1[3-9]\\d{9}")

private fun normalizeOcrDateTime(text: String): String? {
    val date = datePattern.find(text) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null

    val afterDate = text.substring(date.range.last + 1)
    val prefixAndTime = Regex("(下午|晚上|中午|上午|凌晨)?\\s*(\\d{1,2})\\s*(?:[:：时点])\\s*(\\d{1,2})?").find(afterDate)
    val hourText: String
    val minuteText: String
    val period: String
    if (prefixAndTime != null) {
        period = prefixAndTime.groupValues[1]
        hourText = prefixAndTime.groupValues[2]
        minuteText = prefixAndTime.groupValues[3]
    } else {
        val clockOnly = Regex("(上午|下午|晚上|中午|凌晨)?\\s*(\\d{1,2})\\s*点").find(afterDate)
            ?: Regex("(\\d{1,2})\\s*点").find(afterDate)
            ?: return null
        period = if (clockOnly.groupValues.size > 1) clockOnly.groupValues[1].trim() else ""
        hourText = if (period.isNotBlank()) clockOnly.groupValues[2] else clockOnly.groupValues[1]
        minuteText = "0"
    }

    var hour = hourText.toIntOrNull() ?: return null
    val minute = minuteText.ifBlank { "0" }.toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null

    val periodText = period.ifBlank { afterDate }
    when {
        Regex("下午|晚上").containsMatchIn(periodText) -> if (hour in 1..11) hour += 12
        "中午" in periodText -> if (hour in 1..10) hour += 12
        Regex("凌晨|上午").containsMatchIn(periodText) -> if (hour == 12) hour = 0
    }

    val calendar = Calendar.getInstance().apply {
        isLenient = false
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, day)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return runCatching {
        "%04d-%02d-%02d %02d:%02d".format(year, month, day, hour, minute)
    }.getOrNull()
}

private fun extractScheduleOcrFields(result: MlKitText): String {
    val lines = result.textBlocks.flatMap { it.lines }
        .filter { it.text.isNotBlank() }
        .map { OcrLine(it.text.trim(), it.boundingBox) }
    if (lines.isEmpty()) return ""

    fun labeled(line: OcrLine): LabeledOcrLine? {
        val compact = line.text.replace(Regex("\\s+"), "")
        for ((target, aliases) in scheduleFieldAliases) {
            for (alias in aliases.sortedByDescending { it.length }) {
                if (compact.startsWith(alias)) {
                    val inlineValue = compact.removePrefix(alias).trimStart(':', '：', '、', '-', '—')
                    return LabeledOcrLine(line, target, inlineValue.trim())
                }
            }
        }
        return null
    }

    fun sameRowRightOf(label: LabeledOcrLine): List<OcrLine> {
        val labelBox = label.line.box ?: return emptyList()
        return lines.asSequence()
            .filter { it !== label.line }
            .filter { candidate ->
                val box = candidate.box ?: return@filter false
                box.left >= labelBox.right &&
                    abs(box.centerY() - labelBox.centerY()) <= max(labelBox.height(), box.height())
            }
            .sortedBy { it.box?.left ?: Int.MAX_VALUE }
            .toList()
    }

    fun findPhone(text: String): String? {
        val compactDigits = text.replace(Regex("\\D"), "")
        return phonePattern.find(compactDigits)?.value
    }

    fun cleanPersonName(text: String): String {
        val compact = text.replace(Regex("\\s+"), "")
        val stopAt = listOf("联系电话", "联系电话号码", "联系电话号", "电话", "手机")
            .mapNotNull { alias -> compact.indexOf(alias).takeIf { it >= 0 } }
            .minOrNull()
        val beforeContact = if (stopAt != null) compact.substring(0, stopAt) else compact
        return beforeContact
            .replace(Regex("1[3-9]\\d{9}"), "")
            .trimStart(':', '：', '、', '-', '—')
            .trim()
    }

    val labeledLines = lines.mapNotNull(::labeled)
    val urgentFound = lines.any { Regex("加急|紧急|urgent", RegexOption.IGNORE_CASE).containsMatchIn(it.text) }

    val titleCandidates = lines.filter { line ->
        labeled(line) == null &&
            !Regex("加急|紧急|urgent|接待要求|参观流程|调研参观|落款", RegexOption.IGNORE_CASE).containsMatchIn(line.text) &&
            datePattern.find(line.text) == null &&
            phonePattern.find(line.text) == null
    }
    val heights = titleCandidates.mapNotNull { it.box?.height()?.takeIf { height -> height > 0 } }.sorted()
    val typicalHeight = heights.getOrNull(heights.size / 2) ?: 0
    val prominent = titleCandidates.filter { line ->
        val height = line.box?.height() ?: 0
        typicalHeight == 0 || height >= typicalHeight * 1.2
    }
    val titleLine = (prominent.ifEmpty { titleCandidates }).minByOrNull { it.box?.top ?: Int.MAX_VALUE }

    val personLabel = labeledLines.firstOrNull { it.field == "负责人姓名" }
    val phoneLabel = labeledLines.firstOrNull { it.field == "联系电话" }
    var personName = personLabel?.let { label ->
        val inline = cleanPersonName(label.inlineValue)
        inline.ifBlank {
            sameRowRightOf(label).asSequence()
                .map { cleanPersonName(it.text) }
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
        }
    }.orEmpty()

    // The example notice uses a signature instead of a person-name label.
    if (personName.isBlank()) {
        val maxTop = lines.mapNotNull { it.box?.top }.maxOrNull()
        personName = lines.asSequence()
            .filter { line -> line.box?.top?.let { maxTop == null || it >= maxTop - 400 } != false }
            .map { it.text.replace(Regex("\\s+"), "") }
            .filter { it.matches(Regex("[\\u4e00-\u9fa5]{2,12}(办公室|部门|中心|科|处|组|部|室)")) }
            .lastOrNull()
            .orEmpty()
    }

    val phone = phoneLabel?.let { label ->
        findPhone(label.inlineValue)?.let { return@let it }
        sameRowRightOf(label).asSequence().mapNotNull { findPhone(it.text) }.firstOrNull()
    } ?: findPhone(lines.joinToString(" ") { it.text })

    fun fieldValue(label: LabeledOcrLine): String {
        if (label.field == "负责人姓名" || label.field == "联系电话") return ""
        if (label.field == "日程时间") {
            val rowText = (listOf(label.line.text) + sameRowRightOf(label).map { it.text }).joinToString(" ")
            return normalizeOcrDateTime(rowText).orEmpty()
        }
        if (label.field == "日程内容") {
            val startIndex = lines.indexOf(label.line)
            val content = mutableListOf<String>()
            val inline = label.inlineValue.trim()
            if (inline.isNotBlank()) content += inline
            for (line in lines.drop(startIndex + 1)) {
                if (Regex("接待要求|落款|负责人|参加人员|联系电话").containsMatchIn(line.text)) break
                val compact = line.text.trim()
                if (compact.isNotBlank()) content += compact
            }
            return content.joinToString("\n").trim()
        }
        if (label.inlineValue.isNotBlank()) return label.inlineValue
        return sameRowRightOf(label).joinToString("") { it.text.trim() }.trim()
    }

    val extracted = linkedMapOf<String, String>()
    titleLine?.text?.trim()?.takeIf { it.isNotBlank() }?.let { extracted["日程标题"] = it }

    val assignee = listOfNotNull(personName.takeIf { it.isNotBlank() }, phone).joinToString(" ")
    if (assignee.isNotBlank()) extracted["负责人"] = assignee

    labeledLines.filter { it.field != "负责人姓名" && it.field != "联系电话" }.forEach { label ->
        val value = fieldValue(label)
        if (value.isNotBlank()) extracted[label.field] = value
    }

    // Fallback: recognize date and time from the notice even if the OCR line is split.
    if (extracted["日程时间"] == null) {
        lines.map { it.text }.joinToString(" ").let { wholeText ->
            normalizeOcrDateTime(wholeText)?.let { extracted["日程时间"] = it }
        }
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
    Row(Modifier.fillFillWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            modifier = Modifier.weight(1f), enabled = !processing,
            onClick = { imagePicker.launch("image/*") },
        ) { Text("选择图片识别") }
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
