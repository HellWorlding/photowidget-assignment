package com.photowidget.server

import com.photowidget.server.storage.Dimensions
import com.photowidget.server.storage.ImageDimensions
import com.photowidget.server.storage.ImageFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ImageDimensionsTest {
    private fun jpeg(b: ByteArray) = ImageDimensions.read(b, ImageFormat.JPEG)
    private fun heic(b: ByteArray) = ImageDimensions.read(b, ImageFormat.HEIC)

    @Test
    fun `PNG 는 IHDR 의 가로 세로`() {
        assertEquals(Dimensions(8000, 8000), ImageDimensions.read(TestImages.png(8000, 8000), ImageFormat.PNG))
        assertEquals(Dimensions(8001, 10), ImageDimensions.read(TestImages.png(8001, 10), ImageFormat.PNG))
        assertNull(ImageDimensions.read(TestImages.png(1, 1).copyOf(20), ImageFormat.PNG))
    }

    @Test
    fun `JPEG SOF0 과 SOF2`() {
        assertEquals(Dimensions(640, 480), jpeg(TestImages.jpeg(640, 480, sof = 0xC0)))
        assertEquals(Dimensions(9000, 10), jpeg(TestImages.jpeg(9000, 10, sof = 0xC2)))
    }

    @Test
    fun `JPEG APP 여러 개와 채움 바이트 뒤의 SOF`() {
        assertEquals(Dimensions(300, 200), jpeg(TestImages.jpeg(300, 200, app = 5, fill = 4)))
    }

    @Test
    fun `JPEG SOF 없이 SOS 면 null`() {
        val b = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDA.toByte(), 0, 2, 1, 2)
        assertNull(jpeg(b))
    }

    @Test
    fun `JPEG 길이 필드가 파일 끝을 넘으면 예외 없이 null`() {
        val b = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0xFF.toByte(), 0xFF.toByte(), 1)
        assertNull(jpeg(b))
        assertNull(jpeg(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertNull(jpeg(TestImages.jpeg(10, 10).copyOf(8))) // SOF 한가운데서 잘림
    }

    @Test
    fun `HEIC 는 ispe 중 가장 큰 값`() {
        assertEquals(Dimensions(4000, 3000), heic(TestImages.heic(4000L to 3000L)))
        assertEquals(Dimensions(9000, 3000), heic(TestImages.heic(160L to 120L, 9000L to 3000L)))
        assertEquals(Dimensions(4000, 3000), heic(TestImages.heic(4000L to 3000L, 160L to 120L)))
    }

    @Test
    fun `HEIC 잘렸거나 길이가 이상하면 null`() {
        val ok = TestImages.heic(100L to 100L)
        assertNull(heic(ok.copyOf(ok.size - 3))) // 잘린 박스
        assertNull(heic(ok.copyOf(24))) // meta 없음
        // 모든 박스 길이를 0 으로: ftyp 가 끝까지를 차지해 meta 에 닿지 못한다
        val zero = ok.copyOf().also { it[0] = 0; it[1] = 0; it[2] = 0; it[3] = 0 }
        assertNull(heic(zero))
        // 길이 1(64비트) 인데 뒤가 모자람, 길이가 헤더보다 작음
        assertNull(heic(byteArrayOf(0, 0, 0, 1, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 0, 0)))
        assertNull(heic(byteArrayOf(0, 0, 0, 4, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())))
    }

    @Test
    fun `HEIC 64비트 박스 크기도 읽는다`() {
        val ok = TestImages.heic(5000L to 4000L)
        val ftypLen = 8 + 12
        val ftyp64 = ok.copyOfRange(0, 4) + ok.copyOfRange(4, 8) // 크기 필드 자리 유지용
        val big = byteArrayOf(0, 0, 0, 1) + "ftyp".toByteArray() + ByteArray(7) + byteArrayOf((ftypLen + 8).toByte()) +
            ok.copyOfRange(8, ftypLen) + ok.copyOfRange(ftypLen, ok.size)
        assertEquals(ftyp64.size, 8)
        assertEquals(Dimensions(5000, 4000), heic(big))
    }

    @Test
    fun `JPEG 에 SOF 가 둘이면 판정을 속이는 파일로 보고 null`() {
        assertNull(jpeg(TestImages.jpegTwoSof(100, 100, 9000, 9000)))
    }

    @Test
    fun `HEIC 주 항목에 ispe 가 연결돼 있지 않으면 null`() {
        assertNull(heic(TestImages.heicLinked(0, 100L to 100L)))
        assertNull(heic(TestImages.heicLinked(3, 100L to 100L))) // 없는 속성 번호
        // 주 항목은 작은 타일 크기에 연결돼 있어도 판정은 모든 ispe 중 큰 값
        assertEquals(Dimensions(8001, 8001), heic(TestImages.heicLinked(1, 512L to 512L, 8001L to 8001L)))
    }

    @Test
    fun `디코더를 import 하지 않는다`() {
        val src = java.io.File("src/main/kotlin/com/photowidget/server/storage/ImageDimensions.kt").readText()
        assert(!src.contains("javax.imageio") && !src.contains("java.awt"))
    }
}
