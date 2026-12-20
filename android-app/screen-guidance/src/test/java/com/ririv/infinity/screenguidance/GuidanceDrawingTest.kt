package com.ririv.infinity.screenguidance

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GuidanceDrawingTest {
    @Test
    fun `按原顺序组合描边箭头折线和说明`() {
        val drawing = GuidanceDrawing.parse(JSONArray("""[
            {"type":"box","color":"blue","from":[0,0],"to":[1,1]},
            {"type":"arrow","color":"yellow","from":[0.5,0.2],"to":[0.5,0.8]},
            {"type":"path","color":"mint","points":[[0,0],[1,1],[0.2,0.4]]},
            {"type":"label","color":"blue","at":[0.5,0.1],"text":"点这里"}
        ]"""))
        assertEquals(listOf("Box", "Arrow", "Path", "Label"), drawing.marks.map { it.javaClass.simpleName })
        val box = drawing.marks.first() as GuidanceDrawing.Mark.Box
        assertEquals(GuidanceDrawing.Point.of(0f, 0f), box.from)
        assertEquals(GuidanceDrawing.Point.of(1f, 1f), box.to)
    }

    @Test
    fun `拒绝越界坐标和不受支持的外部内容`() {
        for (command in listOf(
            """{"type":"arrow","color":"blue","from":[-0.1,0],"to":[1,1]}""",
            """{"type":"label","color":"mint","at":[0,0],"text":"点这里","url":"https://example.com"}""",
        )) assertThrows(IllegalArgumentException::class.java) { GuidanceDrawing.parse(JSONArray("[$command]")) }
    }
}
