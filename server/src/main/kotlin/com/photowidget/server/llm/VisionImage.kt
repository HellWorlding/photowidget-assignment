package com.photowidget.server.llm

import com.photowidget.server.storage.ImageFormat
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

class VisionImage(val base64: String, val mediaType: String)

/**
 * 비전 입력용 사진. Claude 는 이미지 한 장이 5MB 를 넘으면 거절하고 긴 변이 크면 어차피 줄여 보므로,
 * 항상 JPEG 로 다시 인코딩한다(EXIF·위치 같은 메타데이터가 Anthropic 으로 나가지 않게). 크면 긴 변 [MAX_EDGE] 이하로 줄인다(서브샘플링으로 읽어 큰 사진도 메모리를 적게 쓴다).
 * HEIC 는 지원하지 않아 null, 디코딩이 안 되는 큰 사진도 null(사진 없이 진행).
 */
object VisionPhoto {
    const val MAX_EDGE = 1568

    fun prepare(bytes: ByteArray, format: ImageFormat): VisionImage? {
        if (format == ImageFormat.HEIC) return null
        return try {
            val jpeg = downscale(bytes) ?: return null
            VisionImage(Base64.getEncoder().encodeToString(jpeg), "image/jpeg")
        } catch (e: Exception) {
            null
        }
    }

    private fun downscale(bytes: ByteArray): ByteArray? {
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.setInput(input, true, true)
                val longEdge = maxOf(reader.getWidth(0), reader.getHeight(0))
                val param = reader.defaultReadParam
                val step = maxOf(1, longEdge / MAX_EDGE)
                param.setSourceSubsampling(step, step, 0, 0)
                val src = reader.read(0, param)
                val scale = minOf(1.0, MAX_EDGE.toDouble() / maxOf(src.width, src.height))
                val w = maxOf(1, (src.width * scale).toInt())
                val h = maxOf(1, (src.height * scale).toInt())
                val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
                val g = out.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.color = Color.WHITE
                g.fillRect(0, 0, w, h)
                g.drawImage(src, 0, 0, w, h, null)
                g.dispose()
                return ByteArrayOutputStream().also { ImageIO.write(out, "jpeg", it) }.toByteArray()
            } finally {
                reader.dispose()
            }
        }
    }
}
