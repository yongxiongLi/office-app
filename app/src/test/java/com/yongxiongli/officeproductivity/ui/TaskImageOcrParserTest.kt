package com.yongxiongli.officeproductivity.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TaskImageOcrParserTest {
    @Test
    fun noticeFlowAndResponsibleOfficeAreExtractedFromLabeledText() {
        val fields = parseReceptionNoticeFields(
            "参观流程1\n负责人落款：办公室",
        )

        assertEquals("参观流程1", fields["日程内容"])
        assertEquals("办公室", fields["负责人"])
    }
}
