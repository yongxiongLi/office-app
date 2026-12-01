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

    @Test
    fun receptionNoticeExtractsTitleTimeVisitFlowAndUnlabeledFooterSignature() {
        val fields = parseReceptionNoticeFields(
            """
                德阳市新闻传媒中心调研团接待安排
                时间：2026年11月27日（周五）上午10点
                地点：广州国际媒体港3楼302会议室
                参观流程：
                1、一楼大厅迎接——园区沙盘——两大厅经文化长廊
                2、双方座谈交流；
                3、餐厅午餐；
                接待要求：请做好参观准备。
                办公室
                2026年11月26日
            """.trimIndent(),
        )

        assertEquals("德阳市新闻传媒中心调研团接待安排", fields["日程标题"])
        assertEquals("2026-11-27 10:00", fields["日程时间"])
        assertEquals("参观流程1、一楼大厅迎接——园区沙盘——两大厅经文化长廊2、双方座谈交流；3、餐厅午餐；", fields["日程内容"])
        assertEquals("办公室", fields["负责人"])
    }
}
