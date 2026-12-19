package com.photowidget.server

import java.io.ByteArrayOutputStream

/** 테스트용 이미지 바이트. 큰 이미지를 실제로 만들지 않고 헤더만 꾸민다. */
object TestImages {
    private fun ByteArrayOutputStream.u8(v: Int) = write(v)
    private fun ByteArrayOutputStream.u16(v: Int) { write(v shr 8); write(v) }
    private fun ByteArrayOutputStream.u32(v: Long) { u16((v shr 16).toInt() and 0xFFFF); u16(v.toInt() and 0xFFFF) }
    private fun ByteArrayOutputStream.ascii(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))

    fun png(w: Long, h: Long): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        u32(13); ascii("IHDR"); u32(w); u32(h); write(byteArrayOf(8, 6, 0, 0, 0)); u32(0)
    }.toByteArray()

    /** [sof] 는 SOF 마커 번호(0xC0, 0xC2 ...). [app] 은 SOF 앞에 넣을 APP 세그먼트 수. */
    fun jpeg(w: Int, h: Int, sof: Int = 0xC0, app: Int = 0, fill: Int = 0): ByteArray = ByteArrayOutputStream().apply {
        u8(0xFF); u8(0xD8)
        repeat(app) { u8(0xFF); u8(0xE1); u16(2 + 4); write(byteArrayOf(1, 2, 3, 4)) }
        repeat(fill) { u8(0xFF) }
        u8(0xFF); u8(sof); u16(8 + 3); u8(8); u16(h); u16(w); write(byteArrayOf(1, 1, 0x11, 0))
        u8(0xFF); u8(0xDA); u16(2); write(byteArrayOf(1, 2, 3))
    }.toByteArray()

    private fun box(type: String, body: ByteArray): ByteArray =
        ByteArrayOutputStream().apply { u32(8L + body.size); ascii(type); write(body) }.toByteArray()

    private fun ispe(w: Long, h: Long): ByteArray =
        box("ispe", ByteArrayOutputStream().apply { u32(0); u32(w); u32(h) }.toByteArray())

    fun heic(vararg sizes: Pair<Long, Long>): ByteArray {
        val ftyp = box("ftyp", ByteArrayOutputStream().apply { ascii("heic"); u32(0); ascii("mif1") }.toByteArray())
        val ipco = box("ipco", sizes.fold(ByteArray(0)) { acc, (w, h) -> acc + ispe(w, h) })
        val meta = box("meta", byteArrayOf(0, 0, 0, 0) + box("iprp", ipco))
        return ftyp + meta
    }
}
