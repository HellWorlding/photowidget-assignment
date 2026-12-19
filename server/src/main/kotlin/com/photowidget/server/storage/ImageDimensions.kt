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

    /** SOS(엔트로피 데이터 시작)까지 읽는다. SOF 가 둘 이상이면 판정을 속이려는 파일로 보고 null(415). */
    private fun jpeg(b: ByteArray): Dimensions? {
        var i = 2 // SOI 다음
        var found: Dimensions? = null
        while (i < b.size) {
            if (u8(b, i) != 0xFF) return null
            while (i < b.size && u8(b, i) == 0xFF) i++ // 채움 바이트
            if (i >= b.size) return null
            val m = u8(b, i++)
            when {
                m == 0xDA -> return found // 엔트로피 데이터 시작: 여기까지 본 SOF 하나가 답
                m == 0x00 || m == 0xD9 -> return null // 잘못된 마커, SOS 전에 EOI
                m == 0x01 || m == 0xD8 || m in 0xD0..0xD7 -> continue // 길이 없는 마커
            }
            if (i + 2 > b.size) return null
            val len = u16(b, i)
            if (len < 2 || i + len > b.size) return null
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                if (len < 8 || found != null) return null
                found = Dimensions(u16(b, i + 5).toLong(), u16(b, i + 3).toLong()) // 정밀도(1), 높이(2), 너비(2)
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

    /**
     * HEIC: `meta` 의 `pitm`(주 항목) 과 `ipma`(항목↔속성 연결)로 주 항목에 붙은 `ispe` 를 찾는다.
     * 주 항목에 `ispe` 가 없으면 null(415). 판정 크기는 주 항목의 `ispe` 와 모든 `ispe` 중 큰 값.
     * 한계: 그리드 이미지의 실제 출력 크기(grid 항목 데이터)는 읽지 않는다 — 주 항목 `ispe` 를 줄여 쓴 파일은 통과할 수 있다.
     */
    private fun heic(b: ByteArray): Dimensions? {
        var primary = -1L
        val props = ArrayList<Dimensions?>() // ipco 안 속성 순서(1부터). ispe 가 아니면 null
        val assoc = HashMap<Long, MutableList<Int>>() // 항목 id → 속성 번호들
        boxes(b, 0, b.size) { t1, s1, e1 ->
            if (t1 == "meta" && s1 + 4 <= e1) boxes(b, s1 + 4, e1) { t2, s2, e2 ->
                when (t2) {
                    "pitm" -> if (s2 + 4 <= e2) {
                        val v = u8(b, s2)
                        primary = if (v == 0 && s2 + 6 <= e2) u16(b, s2 + 4).toLong() else if (s2 + 8 <= e2) u32(b, s2 + 4) else -1L
                    }
                    "iprp" -> boxes(b, s2, e2) { t3, s3, e3 ->
                        if (t3 == "ipco") boxes(b, s3, e3) { t4, s4, e4 ->
                            props.add(if (t4 == "ispe" && s4 + 12 <= e4) Dimensions(u32(b, s4 + 4), u32(b, s4 + 8)) else null)
                        } else if (t3 == "ipma") readIpma(b, s3, e3, assoc)
                    }
                }
            }
        }
        val mine = assoc[primary]?.mapNotNull { idx -> props.getOrNull(idx - 1) } ?: emptyList()
        if (primary < 0 || mine.isEmpty()) return null
        val all = props.filterNotNull()
        return Dimensions(all.maxOf { it.width }, all.maxOf { it.height })
    }

    private fun readIpma(b: ByteArray, s: Int, e: Int, out: HashMap<Long, MutableList<Int>>) {
        if (s + 8 > e) return
        val version = u8(b, s)
        val wide = (u8(b, s + 3) and 1) == 1 // flags 의 마지막 비트: 속성 번호가 15비트(2바이트)
        val count = u32(b, s + 4)
        var p = s + 8
        var n = 0L
        while (n < count && p < e) {
            val id: Long
            if (version < 1) { if (p + 2 > e) return; id = u16(b, p).toLong(); p += 2 } else { if (p + 4 > e) return; id = u32(b, p); p += 4 }
            if (p + 1 > e) return
            val k = u8(b, p++)
            val list = out.getOrPut(id) { mutableListOf() }
            repeat(k) {
                if (wide) { if (p + 2 > e) return; list.add(u16(b, p) and 0x7FFF); p += 2 } else { if (p + 1 > e) return; list.add(u8(b, p) and 0x7F); p += 1 }
            }
            n++
        }
    }
}
