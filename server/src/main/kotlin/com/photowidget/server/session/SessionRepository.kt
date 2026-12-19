package com.photowidget.server.session

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class SessionRepository(private val db: JdbcClient) {
    fun newId(prefix: String) = prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(16)

    fun insertSession(s: SessionRecord) {
        db.sql("INSERT INTO sessions(id, created_at) VALUES (?, ?)").params(s.id, s.createdAt).update()
    }

    fun findSession(id: String): SessionRecord? =
        db.sql("SELECT id, created_at FROM sessions WHERE id = ?").param(id)
            .query { rs, _ -> SessionRecord(rs.getString("id"), rs.getString("created_at")) }.optional().orElse(null)

    fun insertPhoto(id: String, sessionId: String, createdAt: String, analysisJson: String? = null) {
        db.sql("INSERT INTO photos(id, session_id, created_at, analysis_json) VALUES (?, ?, ?, ?)")
            .params(listOf(id, sessionId, createdAt, analysisJson)).update()
    }

    fun photoIds(sessionId: String): List<String> =
        db.sql("SELECT id FROM photos WHERE session_id = ? ORDER BY created_at, id").param(sessionId)
            .query(String::class.java).list().filterNotNull()

    fun upsertSurvey(sessionId: String, s: Survey) {
        db.sql("MERGE INTO surveys(session_id, widgets, style, mood, comment, style_text, mood_text) KEY(session_id) VALUES (?, ?, ?, ?, ?, ?, ?)")
            .params(listOf(sessionId, s.widgets.joinToString(","), s.style, s.mood, s.comment, s.styleText, s.moodText)).update()
    }

    fun findSurvey(sessionId: String): Survey? =
        db.sql("SELECT widgets, style, mood, comment, style_text, mood_text FROM surveys WHERE session_id = ?").param(sessionId)
            .query { rs, _ ->
                Survey(rs.getString("widgets").split(","), rs.getString("style"), rs.getString("mood"), rs.getString("comment"),
                    rs.getString("style_text"), rs.getString("mood_text"))
            }.optional().orElse(null)
}
