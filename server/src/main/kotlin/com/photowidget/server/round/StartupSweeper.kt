package com.photowidget.server.round

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.temporal.ChronoUnit

/** 서버가 뜰 때 PENDING·RUNNING 으로 남은 라운드·수정을 FAILED 로 닫는다(차감 없음, 설계 3.2). */
@Component
class StartupSweeper(
    private val repo: RoundRepository,
    private val clock: Clock,
    txManager: PlatformTransactionManager,
) : ApplicationRunner {
    private val tx = TransactionTemplate(txManager)

    override fun run(args: ApplicationArguments) {
        sweep()
    }

    fun sweep() {
        val now = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString()
        tx.executeWithoutResult {
            repo.activeRoundIds().forEach { repo.failRound(it, "UPSTREAM_FAILED", now) }
            repo.activeEditIds().forEach { repo.failEdit(it, "UPSTREAM_FAILED", now) }
        }
    }
}
