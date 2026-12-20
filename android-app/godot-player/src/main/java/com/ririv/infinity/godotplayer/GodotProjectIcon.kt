package com.ririv.infinity.godotplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import android.util.Xml
import com.caverock.androidsvg.SVG
import com.caverock.androidsvg.SVGParseException
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.util.Locale
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** Rasterizes a project-declared icon to a small transparent task bitmap. */
internal object GodotProjectIcon {
    private const val EDGE = 96
    private const val TAG = "GodotProjectIcon"

    fun read(pack: File, resource: String): Bitmap? {
        if (resource.isBlank()) return null
        return try {
            readConfigured(pack, resource).also {
                if (it == null) Log.w(TAG, "已配置的 Godot 项目图标无法显示：资源缺失、格式无效或超过限制")
            }
        } catch (error: IOException) {
            Log.w(TAG, "Godot 项目图标不可读", error)
            null
        } catch (error: SVGParseException) {
            Log.w(TAG, "Godot 项目图标不是有效 SVG", error)
            null
        } catch (error: XmlPullParserException) {
            Log.w(TAG, "Godot SVG 图标的 XML 无效", error)
            null
        } catch (error: RuntimeException) {
            Log.w(TAG, "Godot 图标解码器拒绝该文件", error)
            null
        } catch (_: StackOverflowError) {
            // 恶意的内部渲染引用是图标失败，不向播放器主循环传播。
            Log.w(TAG, "Godot SVG 图标的渲染引用过深")
            null
        }
    }

    private fun readConfigured(pack: File, resource: String): Bitmap? {
        val extension = resource.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension !in setOf("png", "webp", "jpg", "jpeg", "svg")) return null
        val data = GodotPackIconEntry.read(pack, resource) ?: return null
        return if (extension == "svg") svg(data) else raster(data)
    }

    private fun svg(data: ByteArray): Bitmap? {
        val xml = data.toString(Charsets.UTF_8)
        if (!isStandaloneSvg(xml)) return null
        val icon = SVG.getFromString(xml)
        val bounds = icon.documentViewBox ?: RectF(0f, 0f, icon.documentWidth, icon.documentHeight)
        if (!bounds.width().isFinite() || !bounds.height().isFinite() || bounds.width() <= 0 || bounds.height() <= 0) return null
        icon.setDocumentViewBox(bounds.left, bounds.top, bounds.width(), bounds.height())
        icon.setDocumentWidth("100%")
        icon.setDocumentHeight("100%")
        return canvas { icon.renderToCanvas(it, RectF(0f, 0f, EDGE.toFloat(), EDGE.toFloat())) }
    }

    private fun isStandaloneSvg(xml: String): Boolean {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(StringReader(xml))
        }
        var elements = 0
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.END_DOCUMENT -> return elements > 0
                XmlPullParser.DOCDECL, XmlPullParser.ENTITY_REF -> return false
                XmlPullParser.START_TAG -> {
                    if (++elements > 1024 || parser.depth > 32) return false
                    // 独立矢量图标不需要脚本、外部资源或嵌入的位图。
                    if (parser.name in setOf("image", "script", "foreignObject", "use")) return false
                    for (index in 0 until parser.attributeCount) {
                        if (parser.getAttributeName(index) == "href") return false
                    }
                }
            }
        }
    }

    private fun raster(data: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        if (options.outWidth !in 1..8192 || options.outHeight !in 1..8192) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize >= 2 * EDGE) options.inSampleSize *= 2
        val source = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
        return try {
            val scale = EDGE.toFloat() / maxOf(source.width, source.height)
            val width = source.width * scale
            val height = source.height * scale
            val x = (EDGE - width) / 2
            val y = (EDGE - height) / 2
            canvas { it.drawBitmap(source, null, RectF(x, y, x + width, y + height), Paint(Paint.FILTER_BITMAP_FLAG)) }
        } finally { source.recycle() }
    }

    private inline fun canvas(draw: (Canvas) -> Unit): Bitmap =
        Bitmap.createBitmap(EDGE, EDGE, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
}
