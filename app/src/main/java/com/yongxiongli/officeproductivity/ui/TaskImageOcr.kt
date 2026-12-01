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

private data class OcrLine(val text: String, val box: Rect?)

private val scheduleDatePattern = Regex("(\\d{4})\\s*(?:年|[-/.])\\s*(\\d{1,2})\\s*(?:月|[-/.])\\s*(\\d{1,2})\\s*日?")
private val scheduleClockPattern = Regex("(上午|下午|晚上|中午|凌晨)?(\\d{1,2})(?:[:：](\\d{1,2})|点(?:(\\d{1,2})分?)?)")

private fun normalizeOcrText(text: String): String = text.replace(Regex("[\\s　]+"), "")

private fun normalizeScheduleDateTime(text: String): String? {
    val compact = normalizeOcrText(text)
    val date = scheduleDatePattern.find(compact) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null

    val tail = compact.substring(date.range.last + 1)
    val clock = scheduleClockPattern.find(tail) ?: return null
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
        calendar.timeInMillis // Force strict date validation.
        "%04d-%02d-%02d %02d:%02d".format(year, month, day, hour, minute)
    }.getOrNull()
}

private fun extractScheduleOcrFields(result: MlKitText): String {
    val lines = result.textBlocks.flatMap { it.lines }
        .filter { it.text.isNotBlank() }
        .map { OcrLine(it.text.trim(), it.boundingBox) }
        .sortedWith(compareBy<OcrLine> { it.box?.top ?: Int.MAX_VALUE }.thenBy { it.box?.left ?: Int.MAX_VALUE })
    if (lines.isEmpty()) return ""

    val compactLines = lines.map { normalizeOcrText(it.text) }
    val fullText = compactLines.joinToString("")

    // Prefer the largest non-label line in the upper part of the notice as its heading.
    val titleLine = lines
        .filter { line ->
            val text = normalizeOcrText(line.text)
            text.isNotBlank() &&
                scheduleDatePattern.find(text) == null &&
                !Regex("^(时|地|间|参观流程|参观事由|接待要求|调研参观人员|调研参观|落款|参观地点)").containsMatchIn(text) &&
                !Regex("^[0-9０-９]+[、.．:]?").containsMatchIn(text)
        }
        .sortedWith(compareByDescending<OcrLine> { it.box?.height() ?: 0 }.thenBy { it.box?.top ?: Int.MAX_VALUE })
        .firstOrNull()

    val scheduleTime = normalizeScheduleDateTime(fullText)

    // Collect the numbered visit itinerary after the section heading; stop at unrelated sections.
    val processIndex = compactLines.indexOfFirst { it.contains("参观流程") || it.contains("参观事由") }
    val processLines = if (processIndex >= 0) {
        val values = mutableListOf<String>()
        for (index in processIndex until compactLines.size) {
            val line = compactLines[index]
            if (index > processIndex && Regex("接待要求|落款|调研参观人员|参加人员|联系电话|办公室|\\d{4}年\\d{1,2}月\\d{1,2}日").containsMatchIn(line)) break
            val value = when {
                line.contains("参观流程") -> line.substringAfter("参观流程").trimStart(':', '：', '、', '-', '—')
                line.contains("参观事由") -> line.substringAfter("参观事由").trimStart(':', '：', '、', '-', '—')
                else -> line
            }
            if (value.isNotBlank()) values += value
        }
        values.joinToString("\n").trim()
    } else {
        compactLines.filter { it.matches(Regex("^[1-9][、.．:].*")) }.joinToString("\n").trim()
    }

    // The issuing office is the sign-off in this notice. It may be a standalone “办公室” line
    // or be OCR'd together with its date, so inspect the bottom of the page and strip the date.
    val signatureCandidates = lines.asReversed().take(12).map { normalizeOcrText(it.text) }
    val signature = signatureCandidates.asSequence()
        .map { candidate -> candidate.substringAfter("落款", candidate).trimStart(':', '：', '、', '-', '—') }
        .map { candidate -> candidate.replace(Regex("\\d{4}年\\d{1,2}月\\d{1,2}日.*$"), "") }
        .map { it.trimEnd(':', '：', '、', '-', '—') }
        .firstOrNull { candidate ->
            candidate == "办公室" || candidate.matches(Regex("[\\u4e00-\\u9fff]{2,12}(办公室|部门|中心|科|处|组|部|室)"))
        }

    val extracted = linkedMapOf<String, String>()
    titleLine?.text?.trim()?.takeIf { it.isNotBlank() }?.let { extracted["日程标题"] = it }
    scheduleTime?.let { extracted["日程时间"] = it }
    if (processLines.isNotBlank()) extracted["日程内容"] = processLines
    if (!signature.isNullOrBlank()) extracted["负责人"] = signature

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
                                message = "识别到了文字，但没有提取到日程字段。请尝试更清晰、完整的通知图片。"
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
