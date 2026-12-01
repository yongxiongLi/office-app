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
    "联系电话", "联系 电话", "日期", "时间", "签名", "办公室意见",
)

private fun normalizeOcrText(text: String): String = text.replace(Regex("[\\s　]+"), "")

private fun normalizeScheduleDateTime(text: String): String? {
    val compact = normalizeOcrText(text)
    val date = scheduleDatePattern.find(compact) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null

    val clock = scheduleClockPattern.find(compact.substring(date.range.last + 1)) ?: return null
    var hour = clock.groupValues[2].toIntOrNull() ?: return null
    val minute = (clock.groupValues[3].ifBlank { clock.groupValues[4] }).ifBlank { "0" }.toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    when (clock.groupValues[1]) {
        "下午", "晚上" -> if (hour in 1..11) hour += 12
        "中午" -> if (hour in 1..10) hour += 12
        "凌晨", "上午" -> if (hour == 12) hour = 0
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

    fun labelIndex(aliases: List<String>): Pair<Int, String>? {
        return lines.indices.asSequence().mapNotNull { index ->
            val found = aliases.sortedByDescending { it.length }.firstOrNull { compact[index].contains(it) }
            found?.let { index to it }
        }.firstOrNull()
    }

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
        val inline = inlineValue(index, alias)
        if (inline.isNotBlank()) return inline
        val right = sameRowRight(index).firstOrNull { it.isNotBlank() }
        if (!right.isNullOrBlank()) return right
        val nextLabelIndex = (index + 1 until lines.size).firstOrNull { i ->
            scheduleLabels.any { compact[i].contains(it) }
        } ?: lines.size
        return (index + 1 until nextLabelIndex).asSequence()
            .map { compact[it] }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
    }

    // In a table the schedule date may be on a different OCR line from “参观时间”.
    // Use that row's right-hand cell first, not the application date elsewhere in the form.
    val timeLabel = labelIndex(listOf("参观时间", "日程时间"))
    val scheduleTime = timeLabel?.let { (index, alias) ->
        val rowText = listOf(lines[index].text, inlineValue(index, alias)) + sameRowRight(index)
        normalizeScheduleDateTime(rowText.joinToString(""))
            ?: run {
                val nextLabelIndex = (index + 1 until lines.size).firstOrNull { i ->
                    scheduleLabels.any { compact[i].contains(it) }
                } ?: lines.size
                normalizeScheduleDateTime((index + 1 until nextLabelIndex).joinToString("") { lines[it].text })
            }
    } ?: normalizeScheduleDateTime(lines.joinToString("") { it.text })

    val reason = valueFor(listOf("参观事由"))
    val visitArea = valueFor(listOf("参观区域"))
    val process = valueFor(listOf("参观流程"))
    val explicitContent = valueFor(listOf("日程内容"))
    val content = listOfNotNull(
        explicitContent.takeIf { it.isNotBlank() },
        process.takeIf { it.isNotBlank() }?.let { "参观流程：$it" },
        reason.takeIf { it.isNotBlank() }?.let { "参观事由：$it" },
        visitArea.takeIf { it.isNotBlank() }?.let { "参观区域：$it" },
    ).distinct().joinToString("\n")

    val assignee = valueFor(listOf("经办人", "负责人", "执行人"))
        .ifBlank { valueFor(listOf("落款")) }
        .ifBlank {
            // Some notices use an unlabelled office signature at the bottom of the page.
            lines.asReversed().take(12).map { normalizeOcrText(it.text) }
                .map { it.substringAfter("落款", it).trimStart(':', '：', '、', '-', '—') }
                .firstOrNull { it.matches(Regex("[\\u4e00-\\u9fff]{2,12}(办公室|部门|中心|科|处|组|部|室)")) }
                .orEmpty()
        }

    val titleLine = lines
        .filter { line ->
            val text = normalizeOcrText(line.text)
            text.isNotBlank() &&
                scheduleDatePattern.find(text) == null &&
                scheduleLabels.none { text.startsWith(it) } &&
                !Regex("^[0-9０-９]+[、.．:]?").containsMatchIn(text)
        }
        .sortedWith(compareByDescending<OcrLine> { it.box?.height() ?: 0 }.thenBy { it.box?.top ?: Int.MAX_VALUE })
        .firstOrNull()

    val extracted = linkedMapOf<String, String>()
    titleLine?.text?.trim()?.takeIf { it.isNotBlank() }?.let { extracted["日程标题"] = it }
    if (content.isNotBlank()) extracted["日程内容"] = content
    scheduleTime?.let { extracted["日程时间"] = it }
    if (assignee.isNotBlank()) extracted["负责人"] = assignee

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
