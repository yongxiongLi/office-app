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

private val scheduleDatePattern = Regex("(\\d{4})\\s*(?:年|[-/.])\\s*(\\d{1,2})\\s*(?:月|[-/.])\\s*(\\d{1,2})\\s*日?")
private val scheduleClockPattern = Regex("(上午|下午|晚上|中午|凌晨)?(\\d{1,2})(?:[:：](\\d{1,2})|[时点](\\d{1,2})?分?)")
private val scheduleLabels = listOf(
    "参观时间", "日程时间", "参观流程", "参观事由", "参观区域", "日程内容",
    "经办人", "负责人", "执行人", "落款", "接待部门", "接待要求", "参观单位", "参观人数",
    "联系电话", "日期", "时间", "签名", "办公室意见",
)

private fun normalizeOcrText(text: String): String = text.replace(Regex("[\\s　]+"), "")

private fun normalizeScheduleDateTime(text: String): String? {
    val compact = normalizeOcrText(text)
    val date = scheduleDatePattern.find(compact) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null

    val timeTail = compact.substring(date.range.last + 1)
    val clock = scheduleClockPattern.find(timeTail) ?: return null
    var hour = clock.groupValues[2].toIntOrNull() ?: return null
    val minute = (clock.groupValues[3].ifBlank { clock.groupValues[4] }).ifBlank { "0" }.toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null

    val periodContext = clock.groupValues[1].ifBlank {
        compact.substring(max(0, date.range.first - 12), date.range.last + 1) + timeTail
    }
    when {
        Regex("下午|晚上").containsMatchIn(periodContext) -> if (hour in 1..11) hour += 12
        "中午" in periodContext -> if (hour in 1..10) hour += 12
        Regex("凌晨|上午").containsMatchIn(periodContext) -> if (hour == 12) hour = 0
    }

    return runCatching {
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
        calendar.timeInMillis
        "%04d-%02d-%02d %02d:%02d".format(year, month, day, hour, minute)
    }.getOrNull()
}

private fun extractScheduleOcrFields(result: MlKitText): String {
    val lines = result.textBlocks.flatMap { it.lines }
        .filter { it.text.isNotBlank() }
        .map { OcrLine(it.text.trim(), it.boundingBox) }
        .sortedWith(compareBy<OcrLine> { it.box?.top ?: Int.MAX_VALUE }.thenBy { it.box?.left ?: Int.MAX_VALUE })
    if (lines.isEmpty()) return ""

    val compact = lines.map { normalizeOcrText(it.text) }
    val fullCompact = compact.joinToString("")
    val pageBottom = lines.mapNotNull { it.box?.bottom }.maxOrNull() ?: 0

    // Reception notice format: the title must be a real heading above the time/location rows;
    // never fall back to short OCR fragments such as “时地”.
    val isReceptionNotice = fullCompact.contains("参观流程") && fullCompact.contains("接待要求")
    if (isReceptionNotice) {
        val fields = linkedMapOf<String, String>()
        val firstMetadataTop = lines.indices
            .filter { index ->
                val line = compact[index]
                line.startsWith("时间") || line.startsWith("时") || line.startsWith("地点") ||
                    line.startsWith("地") || line.contains("调研参观人员") || line.contains("参观流程")
            }
            .mapNotNull { index -> lines[index].box?.top }
            .minOrNull()

        val headingCandidates = lines.indices.filter { index ->
            val line = compact[index]
            val top = lines[index].box?.top
            line.length >= 8 && scheduleDatePattern.find(line) == null &&
                !Regex("^[0-9０-９]+[、.．:]?").containsMatchIn(line) &&
                !listOf("时", "时间", "地", "地点", "参观流程", "接待要求", "调研参观人员", "广州台人员")
                    .any { line.startsWith(it) } &&
                (firstMetadataTop?.let { top == null || top < it } ?: (top == null || pageBottom == 0 || top < pageBottom * 0.35f))
        }
        val heading = headingCandidates
            .map { lines[it].text.trim() }
            .firstOrNull { it.contains("接待安排") || it.contains("参观安排") || it.contains("日程") }
            ?: headingCandidates.map { lines[it].text.trim() }.maxByOrNull { it.length }
        heading?.takeIf { it.isNotBlank() }?.let { fields["日程标题"] = it }

        // The schedule date is the first date followed by a clock. The later footer date has
        // no clock, so it cannot replace the actual visit time.
        normalizeScheduleDateTime(fullCompact)?.let { fields["日程时间"] = it }

        // Keep numbered visit-flow entries (including wrapped parts of entry 1), and stop at
        // the next section. This avoids mixing the unrelated reception requirements into content.
        val processStart = fullCompact.indexOf("参观流程")
        val processEnd = listOf("接待要求", "办公室意见", "落款")
            .mapNotNull { marker -> fullCompact.indexOf(marker, (processStart + "参观流程".length).coerceAtLeast(0)).takeIf { it >= 0 } }
            .minOrNull() ?: fullCompact.length
        if (processStart >= 0 && processEnd > processStart) {
            val rawProcess = fullCompact.substring(processStart + "参观流程".length, processEnd)
                .trimStart(':', '：', '、', '-', '—')
            val itemStarts = Regex("(?<![0-9])([1-9])[、.．]").findAll(rawProcess).map { it.range.first }.toList()
            val processText = if (itemStarts.isEmpty()) {
                rawProcess
            } else {
                rawProcess.substring(itemStarts.first()).replace(Regex("(?<![0-9])(?=[1-9][、.．])"), "\n")
            }.trim()
            processText.takeIf { it.isNotBlank() }?.let { fields["日程内容"] = it }
        }

        // “办公室” in the footer (possibly OCR-joined with the date) is the responsible party.
        // Only inspect the bottom of the page and exclude “办公室意见” labels.
        val footerTop = if (pageBottom > 0) pageBottom * 0.72f else 0f
        val officeSignature = lines.indices.asSequence()
            .filter { index -> lines[index].box?.top?.let { it >= footerTop } ?: true }
            .map { compact[index] }
            .map { it.substringBefore(Regex("\\d{4}年")) }
            .firstOrNull { it.contains("办公室") && !it.contains("办公室意见") }
        if (officeSignature != null) fields["负责人"] = "办公室"

        if (fields.isNotEmpty()) {
            return fields.entries.joinToString("\n") { (label, value) -> "$label：$value" }
        }
    }

    val titleTopLimit = if (pageBottom > 0) pageBottom * 0.4f else Float.MAX_VALUE

    fun labelIndex(aliases: List<String>): Pair<Int, String>? =
        lines.indices.asSequence().mapNotNull { index ->
            val alias = aliases.sortedByDescending { it.length }.firstOrNull { compact[index].contains(it) }
            alias?.let { index to it }
        }.firstOrNull()

    fun inlineValue(index: Int, alias: String): String {
        val text = compact[index]
        val start = text.indexOf(alias) + alias.length
        if (start >= text.length) return ""
        var value = text.substring(start).trimStart(':', '：', '、', '-', '—', '|')
        val nextField = scheduleLabels.mapNotNull { label -> value.indexOf(label).takeIf { it >= 0 } }.minOrNull()
        if (nextField != null) value = value.substring(0, nextField)
        return value.trim()
    }

    fun sameRowRight(index: Int): List<String> {
        val anchor = lines[index].box ?: return emptyList()
        return lines.indices.asSequence()
            .filter { it != index }
            .mapNotNull { candidateIndex ->
                val box = lines[candidateIndex].box ?: return@mapNotNull null
                if (box.left >= anchor.right && abs(box.centerY() - anchor.centerY()) <= max(anchor.height(), box.height())) {
                    compact[candidateIndex]
                } else null
            }
            .toList()
    }

    fun valueFor(aliases: List<String>): String {
        val (index, alias) = labelIndex(aliases) ?: return ""
        inlineValue(index, alias).takeIf { it.isNotBlank() }?.let { return it }
        sameRowRight(index).firstOrNull { it.isNotBlank() }?.let { return it }
        val nextLabelIndex = (index + 1 until lines.size).firstOrNull { i ->
            scheduleLabels.any { compact[i].contains(it) }
        } ?: lines.size
        return (index + 1 until nextLabelIndex).asSequence()
            .map { compact[it] }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
    }

    val titleCandidates = lines.indices.filter { index ->
        val text = compact[index]
        val top = lines[index].box?.top ?: Int.MAX_VALUE
        top <= titleTopLimit && text.isNotBlank() &&
            scheduleDatePattern.find(text) == null &&
            scheduleLabels.none { text.startsWith(it) } &&
            !Regex("^[0-9０-９]+[、.．:]?").containsMatchIn(text)
    }
    val titleLine = titleCandidates
        .map { lines[it] }
        .filter { Regex("申请表|登记表|申请单|安排|通知|方案|日程").containsMatchIn(normalizeOcrText(it.text)) }
        .maxByOrNull { it.box?.height() ?: 0 }
        ?: titleCandidates.map { lines[it] }.maxByOrNull { it.box?.height() ?: 0 }
        ?: lines.firstOrNull()

    val timeLabel = labelIndex(listOf("参观时间", "日程时间"))
    val scheduleTime = timeLabel?.let { (index, alias) ->
        val rowText = (listOf(lines[index].text, inlineValue(index, alias)) + sameRowRight(index)).joinToString("")
        normalizeScheduleDateTime(rowText)
            ?: run {
                val nextLabelIndex = (index + 1 until lines.size).firstOrNull { i ->
                    scheduleLabels.any { compact[i].contains(it) }
                } ?: lines.size
                normalizeScheduleDateTime((index + 1 until nextLabelIndex).joinToString("") { lines[it].text })
            }
    } ?: normalizeScheduleDateTime(lines.joinToString("") { it.text })

    val reason = valueFor(listOf("参观事由"))
    val handler = valueFor(listOf("经办人", "负责人", "执行人", "落款"))
    val phoneCell = valueFor(listOf("联系电话"))
    val phone = Regex("\\d{7,15}").find(phoneCell.filter { it.isDigit() })?.value.orEmpty()

    val extracted = linkedMapOf<String, String>()
    titleLine?.text?.trim()?.takeIf { it.isNotBlank() }?.let { extracted["日程标题"] = it }
    if (reason.isNotBlank()) extracted["日程内容"] = reason
    scheduleTime?.let { extracted["日程时间"] = it }
    if (handler.isNotBlank()) {
        extracted["负责人"] = if (phone.isNotBlank()) "$handler（电话：$phone）" else handler
    } else if (phone.isNotBlank()) {
        extracted["负责人"] = "电话：$phone"
    }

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
