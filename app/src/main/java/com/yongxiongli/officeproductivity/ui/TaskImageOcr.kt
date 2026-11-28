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
                            // Use OCR bounding-box height as a visual font-size heuristic for the image headline.
                            val headline = result.textBlocks
                                .flatMap { it.lines }
                                .filter { it.text.isNotBlank() }
                                .maxByOrNull { line -> line.boundingBox?.height() ?: 0 }
                            val recognizedLines = result.text.lines().map { line ->
                                Regex("^\\s*参观事由\\s*[:：]").replaceFirst(line, "日程内容：")
                            }
                            val recognizedText = if (headline == null) {
                                recognizedLines.joinToString("\n")
                            } else {
                                buildString {
                                    append("图片大标题：").append(headline.text.trim()).append('\n')
                                    append(
                                        recognizedLines
                                            .filterNot { it.trim() == headline.text.trim() }
                                            .joinToString("\n"),
                                    )
                                }
                            }
                            onTextRecognized(recognizedText)
                            message = "图片文字已识别并填入，可检查或修改字段。"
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
