package com.photowidget.server.storage

import com.photowidget.server.config.AppProperties
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

class StoredPhoto(val bytes: ByteArray, val format: ImageFormat)

/**
 * 사진과 자산(PNG)을 `<data-dir>/photos`, `<data-dir>/assets` 에 둔다.
 * 파일 이름은 서버가 만든 id 뿐이고, id 는 허용 문자만 통과시켜 경로 탈출을 막는다.
 */
@Component
class FileStore(props: AppProperties) {
    private val root: Path = Path.of(props.dataDir).toAbsolutePath().normalize()
    private val photos: Path = root.resolve("photos")
    private val assets: Path = root.resolve("assets")

    init {
        Files.createDirectories(photos)
        Files.createDirectories(assets)
    }

    fun savePhoto(photoId: String, format: ImageFormat, bytes: ByteArray) {
        require(validId(photoId))
        write(photos.resolve("$photoId.${format.extension}"), bytes)
    }

    /** 올린 사진 바이트와 형식. 없거나 id 모양이 틀리면 null. 라운드가 공급자에 참조 사진을 넘길 때 쓴다. */
    fun readPhoto(photoId: String): StoredPhoto? {
        if (!validId(photoId)) return null
        for (format in ImageFormat.entries) {
            val file = photos.resolve("$photoId.${format.extension}")
            if (Files.isRegularFile(file)) return StoredPhoto(Files.readAllBytes(file), format)
        }
        return null
    }

    /** 올린 사진 파일을 지운다(형식을 모르므로 가능한 확장자를 모두). */
    fun deletePhoto(photoId: String) {
        if (!validId(photoId)) return
        for (format in ImageFormat.entries) Files.deleteIfExists(photos.resolve("$photoId.${format.extension}"))
    }

    /** 생성 이미지(자산)를 넣는다. 뒤 조각의 이미지 생성과 테스트가 쓴다. */
    fun putAsset(assetId: String, png: ByteArray) {
        require(validId(assetId))
        write(assets.resolve("$assetId.png"), png)
    }

    /** 자산 PNG 바이트. 없거나 id 모양이 틀리면 null. */
    fun readAsset(assetId: String): ByteArray? {
        if (!validId(assetId)) return null
        val file = assets.resolve("$assetId.png")
        return if (Files.isRegularFile(file)) Files.readAllBytes(file) else null
    }

    private fun write(target: Path, bytes: ByteArray) {
        val tmp = Files.createTempFile(target.parent, ".tmp-", ".part")
        Files.write(tmp, bytes)
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun validId(id: String) = id.isNotEmpty() && id.length <= 64 && id.all { it.isLetterOrDigit() && it.code < 128 || it == '_' }
}
