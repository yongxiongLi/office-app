package com.yongxiongli.officeproductivity.ui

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

private val datePattern = Regex("(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日?")
private val timePattern = Regex("(上午|下午|晚上|中午|凌晨)?(\\d{1,2})(?:时|点|[:：])(\\d{1,2})?分?")
private val phonePattern = Regex("1[3-9]\\d{9}")
private val sectionLabels = listOf(
    "参观时间", "日程时间", "时间", "地点", "参观流程", "流程", "参观事由", "日程内容",
    "调研参观人员", "参观人员", "参与人员", "来访人员", "接待人员", "人员",
    "负责人落款", "统筹部门", "责任部门", "经办人", "负责人", "执行人", "落款",
    "联系电话", "接待要求", "接待部门", "办公室意见", "签名",
)

private fun compact(text: String): String = text.replace(Regex("[\\s　]+"), "")

private fun parseScheduleTime(text: String): String? {
    val source = compact(text)
    val date = datePattern.find(source) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null
    val prefix = source.substring(max(0, date.range.first - 12), date.range.first)
    val suffix = source.substring(date.range.last + 1)
    val clock = timePattern.find(suffix) ?: timePattern.find(prefix + suffix) ?: return null
    var hour = clock.groupValues[2].toIntOrNull() ?: return null
    val minute = clock.groupValues[3].ifBlank { "0" }.toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    val period = clock.groupValues[1].ifBlank { prefix + suffix }
    when {
        Regex("下午|晚上").containsMatchIn(period) -> if (hour in 1..11) hour += 12
        "中午" in period -> if (hour in 1..10) hour += 12
        Regex("凌晨|上午").containsMatchIn(period) -> if (hour == 12) hour = 0
    }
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

private fun isNoticeSection(line: String): Boolean =
    sectionLabels.any { line.startsWith(it) } ||
        Regex("^[^：:]{1,16}(?:人员|地点|时间|流程|要求|落款)[:：]").containsMatchIn(line)

private fun sectionValue(lines: List<String>, labels: List<String>): String? {
    val start = lines.indexOfFirst { line -> labels.any(line::startsWith) }
    if (start < 0) return null
    val label = labels.sortedByDescending { it.length }.first { lines[start].startsWith(it) }
    val inline = lines[start].substring(label.length).trimStart(':', '：', '、', '-', '—')
    val values = mutableListOf<String>()
    if (inline.isNotBlank()) values += inline
    for (index in start + 1 until lines.size) {
        if (isNoticeSection(lines[index])) break
        if (lines[index].isNotBlank()) values += lines[index]
    }
    return values.takeIf { it.isNotEmpty() }?.joinToString("")
}

private fun noticeTimeValue(lines: List<String>): String? {
    val labels = listOf("参观时间", "日程时间", "时间")
    val index = lines.indexOfFirst { line -> labels.any(line::startsWith) }
    if (index < 0) return null
    val label = labels.sortedByDescending { it.length }.first { lines[index].startsWith(it) }
    val inline = lines[index].substring(label.length).trimStart(':', '：', '-', '—')
    if (inline.isNotBlank()) return inline
    return lines.drop(index + 1).firstOrNull { !isNoticeSection(it) }
}

private fun firstVisitStep(lines: List<String>): String? {
    val processIndex = lines.indexOfFirst { it.startsWith("参观流程") || it.startsWith("流程") }
    if (processIndex < 0) return null
    val label = if (lines[processIndex].startsWith("参观流程")) "参观流程" else "流程"
    val flowParts = mutableListOf<String>()
    lines[processIndex].substring(label.length).trimStart(':', '：', '、', '-', '—')
        .takeIf { it.isNotBlank() }?.let(flowParts::add)
    for (index in processIndex + 1 until lines.size) {
        if (lines[index].startsWith("接待要求") || lines[index].startsWith("办公室意见")) break
        if (isNoticeSection(lines[index])) break
        flowParts += lines[index]
    }
    val flowText = flowParts.joinToString("\n")
    val first = Regex("(?:^|\\n)\\s*[1１][、,.．)]").find(flowText) ?: return null
    val stepStart = first.range.first + first.value.indexOfFirst { it == '1' || it == '１' }
    val remaining = flowText.substring(stepStart)
    val nextStep = Regex("(?:^|\\n)\\s*[2-9２-９][、,.．)]").find(remaining)
    val onlyFirstStep = if (nextStep == null) remaining else remaining.substring(0, nextStep.range.first)
    return onlyFirstStep.trim().takeIf { it.isNotBlank() }?.let { "参观流程$it" }
}

/** Parse notice-style schedules using document labels and layout, never specific people or departments. */
internal fun parseReceptionNoticeFields(ocrText: String): Map<String, String> {
    val rawLines = ocrText.lineSequence().map(::compact).filter { it.isNotBlank() }.toList()
    if (rawLines.isEmpty() || !rawLines.any { it.contains("参观流程") || it.contains("接待要求") }) return emptyMap()
    val lines = rawLines.toMutableList()
    // OCR may split the two-character time label across adjacent lines.
    for (index in lines.size - 2 downTo 0) {
        if (lines[index] == "时" && lines[index + 1].startsWith("间")) {
            lines[index] = "时间" + lines[index + 1].removePrefix("间")
            lines.removeAt(index + 1)
        }
    }

    val fields = linkedMapOf<String, String>()
    val firstMetadata = lines.indexOfFirst(::isNoticeSection).takeIf { it >= 0 } ?: lines.size
    val title = lines.take(firstMetadata).firstOrNull { !datePattern.containsMatchIn(it) }
    title?.let { fields["日程标题"] = it }

    sectionValue(lines, listOf("地点", "参观地点"))?.let { fields["地点"] = it }
    val participants = sectionValue(
        lines,
        listOf("调研参观人员", "参观人员", "参与人员", "来访人员", "接待人员", "人员"),
    ) ?: lines.firstOrNull { Regex("^[^：:]{1,16}人员[:：]").containsMatchIn(it) }
        ?.substringAfter('：', "")?.takeIf { it.isNotBlank() }
    participants?.let {
        fields["参与人员"] = it
        fields["出席领导"] = it
    }

    firstVisitStep(lines)?.let { fields["日程内容"] = it }
    sectionValue(lines, listOf("接待要求"))?.let { fields["接待要求"] = it }
    sectionValue(lines, listOf("统筹部门", "责任部门"))?.let { fields["统筹部门"] = it }

    // Only the terminal signature immediately preceding the final document date is a footer owner.
    // Do not infer a person or department from body text when that signature is absent.
    val dateLineIndex = lines.indexOfLast { datePattern.containsMatchIn(it) }
    val footerSignature = if ( dateLineIndex >= 0) {
        val dateLine = lines[dateLineIndex]
        val dateMatch = datePattern.find(dateLine)
        val sameLineSignature = dateMatch?.let { dateLine.substring(0, it.range.first) }.orEmpty()
        val candidate = sameLineSignature.ifBlank { lines.getOrNull(dateLineIndex - 1).orEmpty() }
        val requirementIndex = lines.indexOfLast { it.startsWith("接待要求") }
        val candidateIndex = if (sameLineSignature.isNotBlank()) dateLineIndex else dateLineIndex - 1
        candidate.takeIf {
            candidateIndex >= 0 && (requirementIndex < 0 || candidateIndex > requirementIndex) &&
                !datePattern.containsMatchIn(it) && !Regex("^[0-9０-９]+[、.．)]").containsMatchIn(it) &&
                !isNoticeSection(it)
        }
    } else null
    footerSignature?.let { fields["负责人"] = it }

    noticeTimeValue(lines)?.let { parseScheduleTime(it) }?.let { fields["日程时间"] = it }
    return fields
}

private fun extractScheduleOcrFields(result: MlKitText): String {
    val noticeFields = parseReceptionNoticeFields(result.text)
    if (noticeFields.isNotEmpty()) {
        return noticeFields.entries.joinToString("\n") { (label, value) -> "$label：$value" }
    }

    val lines = result.textBlocks.flatMap { it.lines }
        .filter { it.text.isNotBlank() }
        .map { OcrLine(it.text.trim(), it.boundingBox) }
        .sortedWith(compareBy<OcrLine> { it.box?.top ?: Int.MAX_VALUE }.thenBy { it.box?.left ?: Int.MAX_VALUE })
    if (lines.isEmpty()) return ""
    val texts = lines.map { compact(it.text) }
    val allText = texts.joinToString("\n")
    val pageBottom = lines.mapNotNull { it.box?.bottom }.maxOrNull() ?: 0

    fun findLabel(aliases: List<String>): Pair<Int, String>? = lines.indices.firstNotNullOfOrNull { index ->
        aliases.sortedByDescending { it.length }.firstOrNull { texts[index].contains(it) }?.let { index to it }
    }
    fun valueInline(index: Int, label: String): String {
        val raw = texts[index]
        val start = raw.indexOf(label) + label.length
        if (start >= raw.length) return ""
        var value = raw.substring(start).trimStart(':', '：', '、', '-', '—', '|')
        val next = sectionLabels.mapNotNull { candidate -> value.indexOf(candidate).takeIf { it >= 0 } }.minOrNull()
        if (next != null) value = value.substring(0, next)
        return value.trim()
    }
    fun valuesToRight(index: Int): List<String> {
        val anchor = lines[index].box ?: return emptyList()
        return lines.indices.asSequence().filter { it != index }.mapNotNull { candidateIndex ->
            val box = lines[candidateIndex].box ?: return@mapNotNull null
            if (box.left >= anchor.right && abs(box.centerY() - anchor.centerY()) <= max(anchor.height(), box.height()) * 1.5f) {
                candidateIndex to texts[candidateIndex]
            } else null
        }.sortedBy { lines[it.first].box?.left ?: Int.MAX_VALUE }.map { it.second }.toList()
    }
    fun fieldValue(aliases: List<String>): String {
        val (index, label) = findLabel(aliases) ?: return ""
        valueInline(index, label).takeIf { it.isNotBlank() }?.let { return it }
        valuesToRight(index).firstOrNull { it.isNotBlank() }?.let { return it }
        val next = (index + 1 until lines.size).firstOrNull { i -> sectionLabels.any { texts[i].contains(it) } } ?: lines.size
        return (index + 1 until next).asSequence().map { texts[it] }.firstOrNull { it.isNotBlank() }.orEmpty()
    }

    val titleCandidates = lines.indices.filter { index ->
        val top = lines[index].box?.top ?: Int.MAX_VALUE
        val line = texts[index]
        (pageBottom == 0 || top <= pageBottom * 0.4f) && line.isNotBlank() &&
            datePattern.find(line) == null && sectionLabels.none { line.startsWith(it) } &&
            !Regex("^[0-9０-９]+[、.．:]?").containsMatchIn(line)
    }
    val title = titleCandidates.map { lines[it] }
        .filter { Regex("申请表|登记表|申请单|接待安排|参观安排|日程|通知|方案").containsMatchIn(compact(it.text)) }
        .maxByOrNull { it.box?.height() ?: 0 }
        ?: titleCandidates.map { lines[it] }.maxByOrNull { it.box?.height() ?: 0 }

    val reason = fieldValue(listOf("参观事由"))
    val process = findLabel(listOf("参观流程"))
    val content = if (process != null) {
        val (start, label) = process
        val collected = mutableListOf<String>()
        valueInline(start, label).takeIf { it.isNotBlank() }?.let { collected += it }
        for (i in start + 1 until lines.size) {
            val line = texts[i]
            if (Regex("接待要求|办公室意见|落款|签名|调研参观人员").containsMatchIn(line)) break
            if (sectionLabels.any { line.startsWith(it) } && !Regex("^[1-9][、.．].*").matches(line)) break
            if (line.isNotBlank()) collected += line
        }
        collected.joinToString("\n")
    } else reason

    val time = findLabel(listOf("参观时间", "日程时间"))?.let { (index, label) ->
        parseScheduleTime(listOf(lines[index].text, valueInline(index, label), valuesToRight(index).joinToString("")).joinToString(""))
            ?: parseScheduleTime((index until lines.size).joinToString("") { lines[it].text })
    } ?: parseScheduleTime(allText)

    val handler = fieldValue(listOf("负责人落款", "经办人", "负责人", "执行人"))
        .ifBlank {
            lines.asReversed().asSequence().map { compact(it.text) }
                .firstOrNull { it.startsWith("落款") || it.endsWith("办公室") }
                ?.substringAfter("落款", "")?.trimStart(':', '：').orEmpty()
        }
    val phone = Regex("\\d{7,15}").find(fieldValue(listOf("联系电话", "电话")).filter { it.isDigit() })?.value.orEmpty()

    val fields = linkedMapOf<String, String>()
    title?.text?.trim()?.takeIf { it.isNotBlank() }?.let { fields["日程标题"] = it }
    if (content.isNotBlank()) fields["日程内容"] = content
    time?.let { fields["日程时间"] = it }
    if (handler.isNotBlank()) fields["负责人"] = if (phone.isNotBlank()) "$handler（电话：$phone）" else handler
    else if (phone.isNotBlank()) fields["负责人"] = "电话：$phone"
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
                        if (result.text.isBlank()) message = "没有识别到文字，请尝试更清晰的图片。"
                        else {
                            val recognizedText = extractScheduleOcrFields(result)
                            if (recognizedText.isBlank()) message = "识别到了文字，但没有提取到日程字段。"
                            else {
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
        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !processing, onClick = { imagePicker.launch("image/*") }) {
            Text("选择图片识别")
        }
    }
    if (message.isNotBlank()) Text(message)
}
