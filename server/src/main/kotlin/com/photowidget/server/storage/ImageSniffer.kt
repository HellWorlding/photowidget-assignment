package com.photowidget.server.storage

enum class ImageFormat(val extension: String) { JPEG("jpg"), PNG("png"), HEIC("heic") }

/** 파일 앞부분 바이트(매직 넘버)로만 형식을 판정한다. 확장자·Content-Type 은 보지 않는다. */
object ImageSniffer {
    private val heicBrands = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "mif1", "msf1")

    fun sniff(head: ByteArray): ImageFormat? = when {
        startsWith(head, 0xFF, 0xD8, 0xFF) -> ImageFormat.JPEG
        startsWith(head, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> ImageFormat.PNG
        head.size >= 12 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp" &&
            String(head, 8, 4, Charsets.ISO_8859_1) in heicBrands -> ImageFormat.HEIC
        else -> null
    }

    private fun startsWith(head: ByteArray, vararg magic: Int): Boolean =
        head.size >= magic.size && magic.indices.all { head[it] == magic[it].toByte() }
}
