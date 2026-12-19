package com.photowidget.server.quota

import com.photowidget.server.session.Quota
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component

/** 횟수·후보 수 상수의 유일한 자리(계약 1.2, 설계 3.2). */
object QuotaPolicy {
    const val ROUNDS_MAX = 2
    const val EDITS_MAX = 5
    const val CANDIDATES_PER_ROUND = 3

    /** 라운드 하나가 공급자를 부르는 최대 횟수: 후보마다 첫 호출 + 실패 시 재시도 1회. */
    const val IMAGE_CALLS_PER_ROUND_MAX = CANDIDATES_PER_ROUND * 2

    fun roundAllowed(roundsUsed: Int) = roundsUsed < ROUNDS_MAX
    fun editAllowed(editsUsed: Int) = editsUsed < EDITS_MAX
}

/**
 * 세션별 사용 횟수. 차감([chargeRound], [chargeEdit])은 작업이 끝나는 곳(RoundRunner·EditRunner)의
 * 상태 변경 트랜잭션 안에서만 부른다.
 */
@Component
class QuotaStore(private val db: JdbcClient) {
    fun of(sessionId: String): Quota =
        db.sql("SELECT rounds_used, edits_used FROM sessions WHERE id = ?").param(sessionId)
            .query { rs, _ -> Quota.of(rs.getInt("rounds_used"), rs.getInt("edits_used")) }
            .optional().orElse(Quota.fresh())

    fun chargeRound(sessionId: String) {
        db.sql("UPDATE sessions SET rounds_used = rounds_used + 1 WHERE id = ?").param(sessionId).update()
    }

    fun chargeEdit(sessionId: String) {
        db.sql("UPDATE sessions SET edits_used = edits_used + 1 WHERE id = ?").param(sessionId).update()
    }
}
