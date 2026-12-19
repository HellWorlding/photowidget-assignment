package com.photowidget.server.round

import com.photowidget.server.job.JobStatus
import com.photowidget.server.port.Palette
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet

private fun Palette.encode() = listOf(primary, accent, background, text).joinToString(",")
private fun decodePalette(s: String?): Palette? =
    s?.split(",")?.takeIf { it.size == 4 }?.let { Palette(it[0], it[1], it[2], it[3]) }

private const val ACTIVE_SQL = "('PENDING','RUNNING')"

@Repository
class RoundRepository(private val db: JdbcClient) {
    // ---- 라운드 ----
    private fun round(rs: ResultSet) = RoundRow(
        rs.getString("id"), rs.getString("session_id"), rs.getString("photo_id"), rs.getString("status"),
        rs.getString("error_code"), rs.getString("brief_json"), decodePalette(rs.getString("palette")), rs.getString("request_text"),
    )

    fun insertRound(id: String, sessionId: String, photoId: String, key: String, now: String, candidateIds: List<String>, requestText: String? = null) {
        db.sql("INSERT INTO rounds(id, session_id, photo_id, status, idempotency_key, created_at, request_text) VALUES (?,?,?,?,?,?,?)")
            .params(listOf<Any?>(id, sessionId, photoId, JobStatus.PENDING, key, now, requestText)).update()
        candidateIds.forEachIndexed { i, cid ->
            db.sql("INSERT INTO candidates(id, round_id, idx, status) VALUES (?,?,?,?)")
                .params(cid, id, i, JobStatus.RUNNING).update()
        }
    }

    fun findRound(id: String): RoundRow? =
        db.sql("SELECT * FROM rounds WHERE id = ?").param(id).query { rs, _ -> round(rs) }.optional().orElse(null)

    fun findRoundByKey(sessionId: String, key: String): RoundRow? =
        db.sql("SELECT * FROM rounds WHERE session_id = ? AND idempotency_key = ?").params(sessionId, key)
            .query { rs, _ -> round(rs) }.optional().orElse(null)

    fun markRoundRunning(id: String): Boolean =
        db.sql("UPDATE rounds SET status = 'RUNNING' WHERE id = ? AND status = 'PENDING'").param(id).update() == 1

    fun saveBrief(id: String, briefJson: String, palette: Palette) {
        db.sql("UPDATE rounds SET brief_json = ?, palette = ? WHERE id = ?").params(briefJson, palette.encode(), id).update()
    }

    /** RUNNING 인 라운드만 끝낸다. 이미 시간 초과로 닫혔으면 false(= 늦은 결과는 버린다). */
    fun finishRound(id: String, status: String, errorCode: String?, now: String): Boolean =
        db.sql("UPDATE rounds SET status = ?, error_code = ?, finished_at = ? WHERE id = ? AND status = 'RUNNING'")
            .params(listOf<Any?>(status, errorCode, now, id)).update() == 1

    /** 시간 초과·재시작 정리. 진행 중인 것만 FAILED 로 바꾸고 아직 도는 후보도 FAILED 로 닫는다. */
    fun failRound(id: String, errorCode: String, now: String): Boolean {
        val n = db.sql("UPDATE rounds SET status = 'FAILED', error_code = ?, finished_at = ? WHERE id = ? AND status IN $ACTIVE_SQL")
            .params(errorCode, now, id).update()
        if (n == 1) db.sql("UPDATE candidates SET status = 'FAILED' WHERE round_id = ? AND status = 'RUNNING'").param(id).update()
        return n == 1
    }

    fun activeRoundIds(): List<String> =
        db.sql("SELECT id FROM rounds WHERE status IN $ACTIVE_SQL").query(String::class.java).list().filterNotNull()

    fun activeRoundId(sessionId: String): String? =
        db.sql("SELECT id FROM rounds WHERE session_id = ? AND status IN $ACTIVE_SQL ORDER BY seq LIMIT 1").param(sessionId)
            .query(String::class.java).optional().orElse(null)

    fun roundSummaries(sessionId: String): List<Map<String, String>> =
        db.sql("SELECT id, status FROM rounds WHERE session_id = ? ORDER BY seq").param(sessionId)
            .query { rs, _ -> mapOf("roundId" to rs.getString("id"), "status" to rs.getString("status")) }.list()

    // ---- 후보 ----
    private fun candidate(rs: ResultSet) =
        CandidateRow(rs.getString("id"), rs.getString("round_id"), rs.getString("status"), rs.getString("asset_id"))

    fun candidates(roundId: String): List<CandidateRow> =
        db.sql("SELECT * FROM candidates WHERE round_id = ? ORDER BY idx").param(roundId).query { rs, _ -> candidate(rs) }.list()

    fun findCandidate(id: String): CandidateRow? =
        db.sql("SELECT * FROM candidates WHERE id = ?").param(id).query { rs, _ -> candidate(rs) }.optional().orElse(null)

    /** 아직 RUNNING 인 후보만 바꾼다(시간 초과로 닫힌 뒤 늦은 결과는 버린다). */
    fun finishCandidate(id: String, status: String, assetId: String?): Boolean =
        db.sql("UPDATE candidates SET status = ?, asset_id = ? WHERE id = ? AND status = 'RUNNING'")
            .params(listOf<Any?>(status, assetId, id)).update() == 1

    // ---- 캐릭터 ----
    private fun character(rs: ResultSet) = CharacterRow(
        rs.getString("id"), rs.getString("session_id"), rs.getString("candidate_id"), rs.getInt("adopted_version"),
        decodePalette(rs.getString("palette"))!!,
    )

    fun insertCharacter(id: String, sessionId: String, candidateId: String, assetId: String, palette: Palette, now: String) {
        db.sql("INSERT INTO characters(id, session_id, candidate_id, adopted_version, palette, created_at) VALUES (?,?,?,?,?,?)")
            .params(id, sessionId, candidateId, 1, palette.encode(), now).update()
        db.sql("INSERT INTO character_versions(character_id, version, asset_id, base_version, instruction, created_at) VALUES (?,?,?,?,?,?)")
            .params(listOf<Any?>(id, 1, assetId, null, null, now)).update()
    }

    fun findCharacter(id: String): CharacterRow? =
        db.sql("SELECT * FROM characters WHERE id = ?").param(id).query { rs, _ -> character(rs) }.optional().orElse(null)

    fun currentCharacterId(sessionId: String): String? =
        db.sql("SELECT id FROM characters WHERE session_id = ? ORDER BY seq DESC LIMIT 1").param(sessionId)
            .query(String::class.java).optional().orElse(null)

    fun versions(characterId: String): List<VersionView> =
        db.sql("SELECT * FROM character_versions WHERE character_id = ? ORDER BY version").param(characterId)
            .query { rs, _ ->
                VersionView(
                    rs.getInt("version"), assetUrl(rs.getString("asset_id"))!!,
                    rs.getInt("base_version").takeUnless { rs.wasNull() }, rs.getString("instruction"), rs.getString("created_at"),
                )
            }.list()

    fun versionAsset(characterId: String, version: Int): String? =
        db.sql("SELECT asset_id FROM character_versions WHERE character_id = ? AND version = ?").params(characterId, version)
            .query(String::class.java).optional().orElse(null)

    fun setAdopted(characterId: String, version: Int) {
        db.sql("UPDATE characters SET adopted_version = ? WHERE id = ?").params(version, characterId).update()
    }

    /** 새 버전을 다음 번호로 넣고 번호를 돌려준다. 채택은 호출한 쪽이 한다. */
    fun addVersion(characterId: String, assetId: String, baseVersion: Int, instruction: String, now: String): Int {
        val next = (db.sql("SELECT MAX(version) FROM character_versions WHERE character_id = ?").param(characterId)
            .query(Int::class.java).single()) + 1
        db.sql("INSERT INTO character_versions(character_id, version, asset_id, base_version, instruction, created_at) VALUES (?,?,?,?,?,?)")
            .params(characterId, next, assetId, baseVersion, instruction, now).update()
        return next
    }

    /** 캐릭터가 나온 라운드의 Brief JSON(수정 지시를 편집 프롬프트로 바꿀 때 쓴다). */
    fun briefJsonOf(characterId: String): String? =
        db.sql(
            "SELECT r.brief_json FROM characters c JOIN candidates d ON d.id = c.candidate_id " +
                "JOIN rounds r ON r.id = d.round_id WHERE c.id = ?",
        ).param(characterId).query(String::class.java).optional().orElse(null)

    // ---- 수정 ----
    private fun edit(rs: ResultSet) = EditRow(
        rs.getString("id"), rs.getString("character_id"), rs.getString("session_id"), rs.getString("status"),
        rs.getInt("base_version"), rs.getInt("result_version").takeUnless { rs.wasNull() }, rs.getBoolean("layout_only"),
        rs.getString("instruction"), rs.getString("error_code"),
    )

    fun insertEdit(id: String, characterId: String, sessionId: String, baseVersion: Int, instruction: String, key: String, now: String) {
        db.sql(
            "INSERT INTO edits(id, character_id, session_id, status, base_version, instruction, idempotency_key, created_at) " +
                "VALUES (?,?,?,?,?,?,?,?)",
        ).params(id, characterId, sessionId, JobStatus.PENDING, baseVersion, instruction, key, now).update()
    }

    fun findEdit(id: String): EditRow? =
        db.sql("SELECT * FROM edits WHERE id = ?").param(id).query { rs, _ -> edit(rs) }.optional().orElse(null)

    fun findEditByKey(characterId: String, key: String): EditRow? =
        db.sql("SELECT * FROM edits WHERE character_id = ? AND idempotency_key = ?").params(characterId, key)
            .query { rs, _ -> edit(rs) }.optional().orElse(null)

    fun markEditRunning(id: String): Boolean =
        db.sql("UPDATE edits SET status = 'RUNNING' WHERE id = ? AND status = 'PENDING'").param(id).update() == 1

    fun finishEdit(id: String, status: String, errorCode: String?, layoutOnly: Boolean, now: String): Boolean =
        db.sql("UPDATE edits SET status = ?, error_code = ?, layout_only = ?, finished_at = ? WHERE id = ? AND status = 'RUNNING'")
            .params(listOf<Any?>(status, errorCode, layoutOnly, now, id)).update() == 1

    fun setEditResult(id: String, version: Int) {
        db.sql("UPDATE edits SET result_version = ? WHERE id = ?").params(version, id).update()
    }

    fun failEdit(id: String, errorCode: String, now: String): Boolean =
        db.sql("UPDATE edits SET status = 'FAILED', error_code = ?, finished_at = ? WHERE id = ? AND status IN $ACTIVE_SQL")
            .params(errorCode, now, id).update() == 1

    fun activeEditIds(): List<String> =
        db.sql("SELECT id FROM edits WHERE status IN $ACTIVE_SQL").query(String::class.java).list().filterNotNull()

    fun activeEditId(sessionId: String): String? =
        db.sql("SELECT id FROM edits WHERE session_id = ? AND status IN $ACTIVE_SQL ORDER BY seq LIMIT 1").param(sessionId)
            .query(String::class.java).optional().orElse(null)

    // ---- 세션 조회용 ----
    fun activeJob(sessionId: String): Map<String, String>? =
        activeRoundId(sessionId)?.let { mapOf("kind" to "round", "id" to it) }
            ?: activeEditId(sessionId)?.let { mapOf("kind" to "edit", "id" to it) }
}
