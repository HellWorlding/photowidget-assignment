package com.photowidget.server.storage

data class Dimensions(val width: Long, val height: Long)

/**
 * 이미지를 디코딩하지 않고 형식별 헤더만 읽어 가로·세로(픽셀)를 구한다. 읽지 못하면(잘림·깨짐) null.
 * 모든 길이는 배열 경계를 검사하고, 반복은 매번 앞으로 나아가므로 끝난다.
 */
object ImageDimensions {
    fun read(b: ByteArray, format: ImageFormat): Dimensions? = try {
        when (format) {
            ImageFormat.PNG -> png(b)
            ImageFormat.JPEG -> jpeg(b)
            ImageFormat.HEIC -> heic(b)
        }
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    private fun u8(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int): Int = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun u32(b: ByteArray, i: Int): Long = (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()
    private fun u64(b: ByteArray, i: Int): Long = (u32(b, i) shl 32) or u32(b, i + 4)
    private fun type(b: ByteArray, i: Int) = String(b, i, 4, Charsets.ISO_8859_1)

    private fun png(b: ByteArray): Dimensions? =
        if (b.size >= 24 && type(b, 12) == "IHDR") Dimensions(u32(b, 16), u32(b, 20)) else null

    private fun jpeg(b: ByteArray): Dimensions? {
        var i = 2 // SOI 다음
        while (i < b.size) {
            if (u8(b, i) != 0xFF) return null
            while (i < b.size && u8(b, i) == 0xFF) i++ // 채움 바이트
            if (i >= b.size) return null
            val m = u8(b, i++)
            when {
                m == 0x00 || m == 0xD9 || m == 0xDA -> return null // 잘못된 마커, EOI, 엔트로피 데이터 시작
                m == 0x01 || m == 0xD8 || m in 0xD0..0xD7 -> continue // 길이 없는 마커
            }
            if (i + 2 > b.size) return null
            val len = u16(b, i)
            if (len < 2 || i + len > b.size) return null
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                if (len < 8) return null
                return Dimensions(u16(b, i + 5).toLong(), u16(b, i + 3).toLong()) // 정밀도(1), 높이(2), 너비(2)
            }
            i += len
        }
        return null
    }

    /** [start, end) 안의 박스를 차례로 돌며 (type, 본문 시작, 본문 끝)을 넘긴다. 깨진 박스를 만나면 거기서 멈춘다. */
    private inline fun boxes(b: ByteArray, start: Int, end: Int, visit: (String, Int, Int) -> Unit) {
        var pos = start
        while (pos + 8 <= end) {
            var size = u32(b, pos)
            var header = 8
            if (size == 1L) {
                if (pos + 16 > end) return
                size = u64(b, pos + 8)
                header = 16
            } else if (size == 0L) {
                size = (end - pos).toLong()
            }
            if (size < header || size > end - pos) return
            val next = pos + size.toInt()
            visit(type(b, pos + 4), pos + header, next)
            pos = next
        }
    }

    private fun heic(b: ByteArray): Dimensions? {
        var w = 0L
        var h = 0L
        var found = false
        boxes(b, 0, b.size) { t1, s1, e1 ->
            if (t1 == "meta" && s1 + 4 <= e1) boxes(b, s1 + 4, e1) { t2, s2, e2 ->
                if (t2 == "iprp") boxes(b, s2, e2) { t3, s3, e3 ->
                    if (t3 == "ipco") boxes(b, s3, e3) { t4, s4, e4 ->
                        if (t4 == "ispe" && s4 + 12 <= e4) {
                            found = true
                            w = maxOf(w, u32(b, s4 + 4))
                            h = maxOf(h, u32(b, s4 + 8))
                        }
                    }
                }
            }
        }
        return if (found) Dimensions(w, h) else null
    }
}
