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

private val datePattern = Regex("(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日?")
private val phonePattern = Regex("1[3-9]\\d{9}")
private val sectionLabels = listOf(
    "参观时间", "日程时间", "参观流程", "参观事由", "参观区域", "日程内容", "经办人", "负责人", "执行人",
    "联系电话", "接待要求", "接待部门", "调研参观人员", "参观单位", "参观人数", "办公室意见", "签名", "落款",
)

private fun compact(text: String): String = text.replace(Regex("[\\s　]+"), "")

private fun parseScheduleTime(text: String): String? {
    val source = compact(text)
    val date = datePattern.find(source) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null

    val before = source.substring(max(0, date.range.first - 16), date.range.first)
    val after = source.substring(date.range.last + 1)
    val clock = Regex("(上午|下午|晚上|中午|凌晨)?(\\d{1,2})(?:时|点|[:：])(\\d{1,2})?分?").find(after)
        ?: Regex("(上午|下午|晚上|中午|凌晨)?(\\d{1,2})点").find(after)
        ?: return null

    var hour = clock.groupValues[2].toIntOrNull() ?: return null
    val minute = clock.groupValues.getOrElse(3) { "" }.ifBlank { "0" }.toIntOrNull() ?: 0
    if (hour !in 0..23 || minute !in 0..59) return null

    val period = clock.groupValues[1].ifBlank { before + after }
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

private fun extractScheduleOcrFields(result: MlKitText): String {
    val lines = result.textBlocks.flatMap { it.lines }
        .filter { it.text.isNotBlank() }
        .map { OcrLine(it.text.trim(), it.boundingBox) }
        .sortedWith(compareBy<OcrLine> { it.box?.top ?: Int.MAX_VALUE }.thenBy { it.box?.left ?: Int.MAX_VALUE })
    if (lines.isEmpty()) return ""

    val texts = lines.map { compact(it.text) }
    val allText = texts.joinToString("")
    val pageBottom = lines.mapNotNull { it.box?.bottom }.maxOrNull() ?: 0

    fun findLabel(aliases: List<String>): Pair<Int, String>? = lines.indices.firstNotNullOfOrNull { index ->
        val alias = aliases.sortedByDescending { it.length }.firstOrNull { texts[index].contains(it) }
        alias?.let { index to it }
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
        return lines.indices.asSequence()
            .filter { it != index }
            .mapNotNull { candidateIndex ->
                val box = lines[candidateIndex].box ?: return@mapNotNull null
                val tolerance = max(anchor.height(), box.height()) * 1.5f
                if (box.left >= anchor.right && abs(box.centerY() - anchor.centerY()) <= tolerance) {
                    candidateIndex to texts[candidateIndex]
                } else null
            }
            .sortedBy { (candidateIndex, _) -> lines[candidateIndex].box?.left ?: Int.MAX_VALUE }
            .map { it.second }
            .toList()
    }

    fun fieldValue(aliases: List<String>): String {
        val (index, label) = findLabel(aliases) ?: return ""
        valueInline(index, label).takeIf { it.isNotBlank() }?.let { return it }
        valuesToRight(index).firstOrNull { it.isNotBlank() }?.let { return it }
        val nextIndex = (index + 1 until lines.size).firstOrNull { candidate ->
            sectionLabels.any { texts[candidate].contains(it) }
        } ?: lines.size
        return (index + 1 until nextIndex).asSequence().map { texts[it] }.firstOrNull { it.isNotBlank() }.orEmpty()
    }

    val titleCandidates = lines.indices.filter { index ->
        val top = lines[index].box?.top ?: Int.MAX_VALUE
        val line = texts[index]
        (pageBottom == 0 || top <= pageBottom * 0.40f) &&
            line.isNotBlank() && datePattern.find(line) == null &&
            sectionLabels.none { line.startsWith(it) } &&
            !Regex("^[0-9０-９]+[、.．:]?").containsMatchIn(line)
    }
    val titleLine = titleCandidates
        .map { lines[it] }
        .filter { Regex("申请表|登记表|申请单|接待安排|参观安排|日程|通知|方案").containsMatchIn(compact(it.text)) }
        .maxByOrNull { it.box?.height() ?: 0 }
        ?: titleCandidates.map { lines[it] }.maxByOrNull { it.box?.height() ?: 0 }

    val reason = fieldValue(listOf("参观事由"))

    // Use flattened reading order as a fallback because ML Kit can split “参观流程” across
    // lines/blocks or put the first numbered item on the heading line.
    val flowStart = allText.indexOf("参观流程")
    val flowEndCandidates = listOf("接待要求", "办公室意见", "落款", "签名")
        .mapNotNull { marker -> allText.indexOf(marker, (flowStart + 4).coerceAtLeast(0)).takeIf { it >= 0 } }
    val flowEnd = flowEndCandidates.minOrNull() ?: allText.length
    val flowText = if (flowStart >= 0 && flowEnd > flowStart) {
        allText.substring(flowStart + "参观流程".length, flowEnd)
            .trimStart(':', '：', '、', '-', '—')
            .replace(Regex("(?=[1-9][、.．])"), "\n")
            .trim()
    } else ""
    val noticeContent = flowText.ifBlank {
        val processLabel = findLabel(listOf("参观流程"))
        if (processLabel == null) "" else {
            val (start, label) = processLabel
            val collected = mutableListOf<String>()
            valueInline(start, label).takeIf { it.isNotBlank() }?.let { collected += it }
            for (index in start + 1 until texts.size) {
                val line = texts[index]
                if (Regex("接待要求|办公室意见|落款|签名|调研参观人员").containsMatchIn(line)) break
                if (Regex("^[1-9][、.．]").containsMatchIn(line)) collected += line
                else if (collected.isNotEmpty()) collected[collected.lastIndex] += line
            }
            collected.joinToString("\n")
        }
    }.ifBlank { reason }

    val visitTimeLabel = findLabel(listOf("参观时间", "日程时间"))
    val scheduleTime = visitTimeLabel?.let { (index, label) ->
        val row = (listOf(lines[index].text, valueInline(index, label)) + valuesToRight(index)).joinToString("")
        parseScheduleTime(row) ?: run {
            val nextIndex = (index + 1 until lines.size).firstOrNull { candidate ->
                sectionLabels.any { texts[candidate].contains(it) }
            } ?: lines.size
            parseScheduleTime((index until nextIndex).joinToString("") { lines[it].text })
        }
    } ?: parseScheduleTime(allText)

    var handler = fieldValue(listOf("经办人", "负责人", "执行人"))
    val phone = phonePattern.find(fieldValue(listOf("联系电话", "联系电话号码", "电话")))?.value.orEmpty()
    if (handler.isBlank()) {
        val officePosition = allText.lastIndexOf("办公室")
        if (officePosition >= 0 && !allText.startsWith("办公室意见", officePosition)) handler = "办公室"
        if (handler.isBlank()) {
            handler = lines.asReversed().asSequence()
                .map { compact(it.text).substringAfter("落款", compact(it.text)).trimStart(':', '：', '、', '-', '—') }
                .map { it.replace(Regex("\\d{4}年\\d{1,2}月\\d{1,2}日.*$"), "") }
                .firstOrNull { it == "办公室" || it.matches(Regex("[\\u4e00-\\u9fff]{2,12}(办公室|部门|中心|科|处|组|部|室)")) }
                .orEmpty()
        }
    }
    handler = handler.replace(phonePattern, "").trim('：', ':', '、', '-', '—', '（', ')', '(')
    val cleanHandler = Regex("[\\u4e00-\\u9fff]{2,12}(?:办公室|部门|中心|科|处|组|部|室)?").find(handler)?.value.orEmpty()

    val extracted = linkedMapOf<String, String>()
    titleLine?.text?.trim()?.takeIf { it.isNotBlank() }?.let { extracted["日程标题"] = it }
    if (noticeContent.isNotBlank()) extracted["日程内容"] = noticeContent
    scheduleTime?.let { extracted["日程时间"] = it }
    if (cleanHandler.isNotBlank()) extracted["负责人"] = if (phone.isNotBlank()) "$cleanHandler（电话：$phone）" else cleanHandler
    else if (phone.isNotBlank()) extracted["负责人"] = "电话：$phone"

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
