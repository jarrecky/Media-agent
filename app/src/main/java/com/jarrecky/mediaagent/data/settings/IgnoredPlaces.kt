package com.jarrecky.mediaagent.data.settings

import com.jarrecky.mediaagent.AppContainer
import com.jarrecky.mediaagent.data.db.EventEntity
import com.jarrecky.mediaagent.data.db.EventStatus
import com.jarrecky.mediaagent.domain.Geo
import com.jarrecky.mediaagent.domain.LatLon
import java.util.UUID
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload

/** "Don't suggest this place" and its undo. */
object IgnoredPlaces {

    /** Adds the place and sets aside events waiting for review there. Returns how many were set aside. */
    suspend fun add(c: AppContainer, center: LatLon, radiusKm: Double, label: String): Int {
        val place = IgnoredPlace(UUID.randomUUID().toString(), center.lat, center.lon, radiusKm, label)
        c.settings.update { it.copy(ignoredPlaces = it.ignoredPlaces + place) }
        ActionLog.record(c.db, ActionKind.PLACE_IGNORED, "Stopped suggesting $label", 1, ActionPayload(placeId = place.id))
        val waiting = c.db.events().withStatus(EventStatus.NEEDS_REVIEW) + c.db.events().withStatus(EventStatus.ANALYZING)
        val affected = waiting.filter { inside(it, place) }
        affected.forEach { c.db.events().update(it.copy(status = EventStatus.IGNORED, ignoredForPlace = true)) }
        return affected.size
    }

    /** Removes the place; events it had set aside come back for review (unless another ignored place covers them). */
    suspend fun remove(c: AppContainer, place: IgnoredPlace) {
        val remaining = c.settings.current().ignoredPlaces.filter { it.id != place.id }
        c.settings.update { it.copy(ignoredPlaces = remaining) }
        c.db.events().withStatus(EventStatus.IGNORED)
            .filter { it.ignoredForPlace && inside(it, place) && remaining.none { r -> inside(it, r) } }
            .forEach { c.db.events().update(it.copy(status = EventStatus.NEEDS_REVIEW, ignoredForPlace = false)) }
    }

    private fun inside(e: EventEntity, p: IgnoredPlace) =
        Geo.distanceKm(LatLon(e.centerLat, e.centerLon), p.center) <= p.radiusKm
}
