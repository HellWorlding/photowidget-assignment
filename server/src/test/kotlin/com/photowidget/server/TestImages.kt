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

    /** 실제로 디코딩되는 JPEG. [exif] 면 SOI 바로 뒤에 `Exif` APP1 세그먼트를 끼운다. */
    fun realJpeg(w: Int, h: Int, exif: Boolean = false): ByteArray {
        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val raw = ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "jpeg", it) }.toByteArray()
        if (!exif) return raw
        val payload = "Exif\u0000\u0000GPS-SECRET".toByteArray(Charsets.ISO_8859_1)
        return ByteArrayOutputStream().apply {
            write(raw, 0, 2); u8(0xFF); u8(0xE1); u16(2 + payload.size); write(payload); write(raw, 2, raw.size - 2)
        }.toByteArray()
    }

    private fun box(type: String, body: ByteArray): ByteArray =
        ByteArrayOutputStream().apply { u32(8L + body.size); ascii(type); write(body) }.toByteArray()

    private fun ispe(w: Long, h: Long): ByteArray =
        box("ispe", ByteArrayOutputStream().apply { u32(0); u32(w); u32(h) }.toByteArray())

    fun heic(vararg sizes: Pair<Long, Long>): ByteArray = heicLinked(1, *sizes)

    /**
     * 주 항목(id 1)을 `pitm` 으로 정하고 `ipma` 로 [linkTo] 번째 속성(1부터)에 연결한다. 0 이면 연결하지 않는다.
     * 실제 HEIC 처럼 주 항목이 자기 `ispe` 를 가져야 크기를 읽을 수 있다.
     */
    fun heicLinked(linkTo: Int, vararg sizes: Pair<Long, Long>): ByteArray {
        val ftyp = box("ftyp", ByteArrayOutputStream().apply { ascii("heic"); u32(0); ascii("mif1") }.toByteArray())
        val pitm = box("pitm", ByteArrayOutputStream().apply { u32(0); u16(1) }.toByteArray())
        val ipco = box("ipco", sizes.fold(ByteArray(0)) { acc, (w, h) -> acc + ispe(w, h) })
        val ipma = box("ipma", ByteArrayOutputStream().apply {
            u32(0); u32(1); u16(1)
            if (linkTo > 0) { u8(1); u8(0x80 or linkTo) } else u8(0)
        }.toByteArray())
        val meta = box("meta", byteArrayOf(0, 0, 0, 0) + pitm + box("iprp", ipco + ipma))
        return ftyp + meta
    }

    /** SOI 바로 뒤에 작은 가짜 SOF 를 끼운 JPEG(뒤에 진짜 큰 SOF). */
    fun jpegTwoSof(fakeW: Int, fakeH: Int, w: Int, h: Int): ByteArray {
        val real = jpeg(w, h)
        val fake = ByteArrayOutputStream().apply { u8(0xFF); u8(0xC0); u16(8 + 3); u8(8); u16(fakeH); u16(fakeW); write(byteArrayOf(1, 1, 0x11, 0)) }.toByteArray()
        return real.copyOfRange(0, 2) + fake + real.copyOfRange(2, real.size)
    }
}
