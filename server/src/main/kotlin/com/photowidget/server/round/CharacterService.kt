package com.photowidget.server.round

import com.photowidget.server.web.ApiException
import org.springframework.stereotype.Service

@Service
class CharacterService(private val repo: RoundRepository) {
    companion object {
        fun view(repo: RoundRepository, c: CharacterRow) =
            CharacterView(c.id, c.sessionId, c.adoptedVersion, repo.versions(c.id), c.palette)
    }

    private fun require(id: String) = repo.findCharacter(id) ?: throw ApiException.notFound("캐릭터를 찾을 수 없어요.")

    /** 계약 2.9. */
    fun get(characterId: String) = view(repo, require(characterId))

    /** 계약 2.10. 이미지 호출도 차감도 없다. 버전은 지워지지 않는다. */
    fun adopt(characterId: String, body: AdoptRequest): CharacterView {
        val c = require(characterId)
        val version = body.version ?: throw ApiException.invalid("버전을 보내 주세요.", "version")
        repo.versionAsset(characterId, version) ?: throw ApiException.notFound("그 버전을 찾을 수 없어요.")
        repo.setAdopted(characterId, version)
        return view(repo, c.copy(adoptedVersion = version))
    }
}
