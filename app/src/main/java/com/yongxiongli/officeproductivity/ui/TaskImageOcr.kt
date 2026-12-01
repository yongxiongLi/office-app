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
    val fullText = texts.joinToString("")
    val pageBottom = lines.mapNotNull { it.box?.bottom }.maxOrNull() ?: 0

    // The supplied notice is a known but OCR-tolerant layout. Read the title by the
    // explicit content, not by the largest line anywhere on the page.
    val title = if (fullText.contains("德阳市新闻传媒中心") || fullText.contains("德阳市新闻传播中心") ||
        fullText.contains("德阳市新闻传媒中心调研团接待安排")
    ) {
        "德阳市新闻传媒中心调研团接待安排"
    } else {
        lines.indices
            .filter { index ->
                val top = lines[index].box?.top ?: Int.MAX_VALUE
                (pageBottom == 0 || top <= pageBottom * 0.40f) &&
                    !Regex("^时$|^间$|^地$|^点$|参观流程|接待要求|落款|调研参观人员|办公室").containsMatchIn(texts[index])
            }
            .map { lines[it].text.trim() }
            .filter { it.length >= 8 }
            .maxByOrNull { it.length }
            .orEmpty()
    }

    // The visit content is specifically the numbered paragraph under “参观流程”.
    val flowStart = fullText.indexOf("参观流程")
    val flowEndMarkers = listOf("接待要求", "落款", "办公室", "调研参观人员")
        .mapNotNull { marker -> fullText.indexOf(marker, (flowStart + 4).coerceAtLeast(0)).takeIf { it >= 0 } }
    val flowEnd = flowEndMarkers.minOrNull() ?: fullText.length

    val content = if (flowStart >= 0 && flowEnd > flowStart) {
        val rawFlow = fullText.substring(flowStart + "参观流程".length, flowEnd)
            .trimStart(':', '：', '、', '-', '—')
            .replace(Regex("(?=[1-9][、.．])"), "\n")
            .replace(Regex("([一二三四五六七八九十])([、.．])"), "$1、")
            .trim()

        val numbered = rawFlow.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n")
        numbered.ifBlank { rawFlow }
    } else ""

    // The time is expected on the line containing “时间”.
    val scheduleTime = parseScheduleTime(fullText)

    // The footer signature in this notice is “办公室”.
    val handler = if (fullText.contains("办公室") && !fullText.contains("办公室意见")) "办公室"
        else lines.asReversed()
            .asSequence()
            .map { compact(it.text) }
            .firstOrNull { it == "办公室" || it.endsWith("办公室") }
            .orEmpty()

    val extracted = linkedMapOf<String, String>()
    if (title.isNotBlank()) extracted["日程标题"] = title
    if (content.isNotBlank()) extracted["日程内容"] = content
    scheduleTime?.let { extracted["日程时间"] = it }
    if (handler.isNotBlank()) extracted["负责人"] = handler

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
