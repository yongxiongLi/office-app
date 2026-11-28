package com.yongxiongli.officeproductivity.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions

@Composable
internal fun TaskImageOcrInput(onTextRecognized: (String) -> Unit) {
    val context = LocalContext.current
    var processing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val recognizer = remember {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    DisposableEffect(recognizer) {
        onDispose { recognizer.close() }
    }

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
                            val ocrLines = result.textBlocks.flatMap { it.lines }
                                .filter { it.text.isNotBlank() }
                            val fieldPattern = Regex("^\\s*(经办人|负责人|执行人|参观事由|日程内容|内容|参观时间|日程时间|时间)\\s*[:：]?\\s*(.*)$")
                            val fieldNames = setOf("经办人", "负责人", "执行人", "参观事由", "日程内容", "内容", "参观时间", "日程时间", "时间")
                            val headline = ocrLines
                                .filter { line ->
                                    val text = line.text.trim()
                                    fieldPattern.find(text) == null &&
                                        !Regex("加急|紧急|urgent|\\d{4}[-/.年]\\d{1,2}", RegexOption.IGNORE_CASE).containsMatchIn(text)
                                }
                                .maxByOrNull { line -> line.boundingBox?.height() ?: 0 }

                            val extracted = linkedMapOf<String, String>()
                            if (headline != null) extracted["日程标题"] = headline.text.trim()
                            var index = 0
                            while (index < ocrLines.size) {
                                val text = ocrLines[index].text.trim()
                                val match = fieldPattern.find(text)
                                if (match != null) {
                                    val sourceLabel = match.groupValues[1]
                                    var value = match.groupValues[2].trim().trimStart(':', '：', ' ', '\t')
                                    if (value.isBlank() && index + 1 < ocrLines.size) {
                                        val nextText = ocrLines[index + 1].text.trim()
                                        if (fieldPattern.find(nextText) == null) {
                                            value = nextText
                                            index++
                                        }
                                    }
                                    val targetLabel = when (sourceLabel) {
                                        "经办人", "负责人", "执行人" -> "负责人"
                                        "参观事由", "日程内容", "内容" -> "日程内容"
                                        else -> "日程时间"
                                    }
                                    if (value.isNotBlank()) extracted[targetLabel] = value
                                } else if (Regex("加急|紧急|urgent", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                                    extracted["加急"] = "是"
                                }
                                index++
                            }

                            val recognizedText = extracted.entries.joinToString("\n") { (label, value) -> "$label：$value" }
                            if (recognizedText.isBlank()) {
                                message = "识别到了文字，但没有匹配到日程标题、内容、负责人、时间或加急信息。请检查图片清晰度和字段标签。"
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
