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

private val datePattern = Regex("(\\d{4})\\s*(?:年|[-/.])\\s*(\\d{1,2})\\s*(?:月|[-/.])\\s*(\\d{1,2})\\s*日?")

private fun normalizeScheduleDateTime(text: String): String? {
    val date = datePattern.find(text) ?: return null
    val year = date.groupValues[1].toIntOrNull() ?: return null
    val month = date.groupValues[2].toIntOrNull() ?: return null
    val day = date.groupValues[3].toIntOrNull() ?: return null

    val timeMatch = Regex("(上午|下午|晚上|中午|凌晨)?\\s*(\\d{1,2})\\s*(?:[:：时点])\\s*(\\d{1,2})?").find(text)
        ?: Regex("(上午|下午|晚上|中午|凌晨)?\\s*(\\d{1,2})\\s*点").find(text)
        ?: return null

    val period = if (timeMatch.groupValues.size > 1) timeMatch.groupValues[1] else ""
    var hour = if (period.isNotBlank()) {
        timeMatch.groupValues[2].toIntOrNull() ?: return null
    } else {
        timeMatch.groupValues[1].toIntOrNull() ?: timeMatch.groupValues[2].toIntOrNull() ?: return null
    }
    val minute = if (timeMatch.groupValues.size > 3) {
        timeMatch.groupValues[3].ifBlank { "0" }.toIntOrNull() ?: 0
    } else 0

    if (hour !in 0..23 || minute !in 0..59) return null
    val periodText = "$period ${text.substring(date.range.last + 1)}"
    when {
        Regex("下午|晚上").containsMatchIn(periodText) -> if (hour in 1..11) hour += 12
        "中午" in periodText -> if (hour in 1..10) hour += 12
        Regex("凌晨|上午").containsMatchIn(periodText) -> if (hour == 12) hour = 0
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
    if (lines.isEmpty()) return ""

    val compactLines = lines.map { it.text.replace(Regex("\\s+"), "") }

    val titleLine = lines
        .filter { line ->
            val text = line.text.replace(Regex("\\s+"), "")
            text.isNotBlank() &&
                datePattern.find(text) == null &&
                !Regex("^(时|地|间|参观流程|接待要求|调研参观人员|调研参观)" ).containsMatchIn(text) &&
                !Regex("\\d{11}").containsMatchIn(text)
        }
        .sortedByDescending { it.box?.height() ?: 0 }
        .firstOrNull()
        ?: lines.firstOrNull()

    val wholeText = compactLines.joinToString(" ")
    val scheduleTime = normalizeScheduleDateTime(wholeText)

    val processIndex = compactLines.indexOfFirst { it.contains("参观流程") }
    val processLines = if (processIndex >= 0) {
        val values = mutableListOf<String>()
        for (line in compactLines.drop(processIndex)) {
            if (line.contains("接待要求") || line.contains("落款") || line.matches(Regex("办公室.*"))) break
            if (line.contains("参观流程")) {
                val process = line.substringAfter("参观流程").trimStart(':', '：', '、', '-', '—')
                if (process.isNotBlank()) values += process
            } else {
                values += line
            }
        }
        values.joinToString("\n").trim()
    } else {
        val numbered = compactLines.filter { it.matches(Regex("[1-9][、.．:].*")) }
        numbered.joinToString("\n").trim()
    }

    val signature = compactLines
        .filter { it.matches(Regex("[\\u4e00-\\u9fa5]{2,12}(办公室|部门|中心|科|处|组|部|室)")) }
        .lastOrNull()
        ?: compactLines
            .filter { it.endsWith("办公室") || it.endsWith("部门") || it.endsWith("中心") }
            .lastOrNull()

    val assignee = if (signature != null) {
        val inlineSignature = signature.substringAfter("落款", "")
            .trimStart(':', '：', '、', '-', '—')
        inlineSignature.ifBlank { signature }
    } else ""

    val extracted = linkedMapOf<String, String>()
    titleLine?.text?.trim()?.takeIf { it.isNotBlank() }?.let { extracted["日程标题"] = it }
    scheduleTime?.let { extracted["日程时间"] = it }
    if (processLines.isNotBlank()) extracted["日程内容"] = processLines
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
        OutlinedButton(
            modifier = Modifier.weight(1f),
            enabled = !processing,
            onClick = { imagePicker.launch("image/*") },
        ) { Text("选择图片识别") }

        OutlinedButton(
            modifier = Modifier.weight(1f),
            enabled = !processing,
            onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip: ClipData? = clipboard.primaryClip
                val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                val uri = item?.uri ?: item?.intent?.data
                if (uri == null || context.contentResolver.getType(uri)?.startsWith("image/") != true) {
                    message = "剪贴板中没有可识别的图片。请先复制图片，或选择图片。"
                } else {
                    recognizeImage(uri)
                }
            },
        ) { Text("粘贴图片识别") }
    }

    if (message.isNotBlank()) Text(message)
}
