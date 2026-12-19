package com.photowidget.server.round

import com.photowidget.server.security.Authorities
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
class RoundController(
    private val rounds: RoundService,
    private val edits: EditService,
    private val characters: CharacterService,
) {
    @PostMapping("/api/sessions/{sessionId}/rounds")
    @PreAuthorize(Authorities.REQUIRES_FREE_TIER)
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun startRound(
        @PathVariable sessionId: String,
        @RequestHeader("Idempotency-Key", required = false) key: String?,
        @RequestBody body: StartRoundRequest,
    ) = rounds.start(sessionId, key, body)

    @GetMapping("/api/rounds/{roundId}")
    fun round(@PathVariable roundId: String) = rounds.view(roundId)

    @PostMapping("/api/sessions/{sessionId}/selection")
    @ResponseStatus(HttpStatus.CREATED)
    fun select(@PathVariable sessionId: String, @RequestBody body: SelectionRequest) = rounds.select(sessionId, body)

    @PostMapping("/api/characters/{characterId}/edits")
    @PreAuthorize(Authorities.REQUIRES_FREE_TIER)
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun startEdit(
        @PathVariable characterId: String,
        @RequestHeader("Idempotency-Key", required = false) key: String?,
        @RequestBody body: StartEditRequest,
    ) = edits.start(characterId, key, body)

    @GetMapping("/api/edits/{editId}")
    fun edit(@PathVariable editId: String) = edits.view(editId)

    @GetMapping("/api/characters/{characterId}")
    fun character(@PathVariable characterId: String) = characters.get(characterId)

    @PutMapping("/api/characters/{characterId}/adopted-version")
    fun adopt(@PathVariable characterId: String, @RequestBody body: AdoptRequest) = characters.adopt(characterId, body)
}
