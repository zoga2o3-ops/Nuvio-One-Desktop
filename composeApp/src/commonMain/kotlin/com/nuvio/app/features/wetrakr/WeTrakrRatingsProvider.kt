package com.nuvio.app.features.wetrakr

import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tracking.TrackingMediaKind
import com.nuvio.app.features.tracking.TrackingMediaReference
import com.nuvio.app.features.tracking.TrackingMutationResult
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingRatingProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Bridges WeTrakr ratings into the desktop app's per-title rating interface. */
internal class WeTrakrRatingsProvider(
    private val sync: WeTrakrSyncRepository,
    private val api: WeTrakrApiClient,
    private val writes: WeTrakrTrackingWrites,
) : TrackingRatingProvider {
    override val providerId = TrackingProviderId.WETRAKR
    override val changes: Flow<Any?> get() = sync.state

    override fun supports(media: TrackingMediaReference): Boolean =
        media.episode == null && writes.resolve(media) != null

    override fun rating(media: TrackingMediaReference): Double? {
        val target = writes.resolve(media) ?: return null
        val type = if (target.isMovie) WeTrakrMediaType.MOVIE else WeTrakrMediaType.SHOW
        return sync.currentProjection().snapshot.ratings.firstOrNull { entry ->
            entry.type.equals(type, ignoreCase = true) &&
                (entry.id != null && target.media?.id == entry.id ||
                    entry.ids.contentId()?.equals(target.ids.contentId(), ignoreCase = true) == true)
        }?.rating
    }

    override suspend fun rate(
        profileId: Int,
        media: TrackingMediaReference,
        rating: Int?,
    ): TrackingMutationResult {
        if (profileId != ProfileRepository.activeProfileId) {
            return TrackingMutationResult(attemptedCount = 1, notFoundCount = 1)
        }
        val scope = sync.currentScope().also {
            if (it.profileId != profileId) throw CancellationException("WeTrakr profile changed")
        }
        val target = writes.resolve(media)
            ?: return TrackingMutationResult(attemptedCount = 1, notFoundCount = 1)
        val type = if (target.isMovie) WeTrakrMediaType.MOVIE else WeTrakrMediaType.SHOW
        val item = buildJsonObject {
            target.putIdentity(this)
            rating?.let { put("rating", it.coerceIn(1, 10)) }
        }
        val response = api.post(
            scope,
            if (rating == null) "/sync/ratings/remove" else "/sync/ratings",
            buildJsonObject { put(if (type == WeTrakrMediaType.MOVIE) "movies" else "shows", buildJsonArray { add(item) }) },
        )
        val missing = response.notFoundCount()
        if (missing == 0) {
            sync.applyRating(
                scope,
                WeTrakrRatingEntry(type = type, ids = target.ids, id = target.media?.id, rating = (rating ?: 0).toDouble()),
                rating?.toDouble(),
            )
        }
        return TrackingMutationResult(attemptedCount = 1, notFoundCount = missing.coerceAtMost(1))
    }
}
