package com.photowidget.server.web

import com.photowidget.server.storage.FileStore
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class AssetController(private val files: FileStore) {
    /** 계약 2.12. 자산 저장소의 PNG 만 내려준다(업로드 원본 사진은 내려주지 않는다). */
    @GetMapping("/api/assets/{assetId}.png")
    fun get(@PathVariable assetId: String): ResponseEntity<ByteArray> {
        val bytes = files.readAsset(assetId) ?: throw ApiException.notFound("이미지를 찾을 수 없어요.")
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(bytes)
    }
}
