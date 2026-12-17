package com.cosmotune.watch

import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.plugin.BuiltInPlugins

/** A camera has no schedule. Keep the player in the same directory and prefer nearby cameras. */
suspend fun WatchRepository.liveAlternatives(current: Channel, limit: Int): List<LiveNowItem> {
    if (limit <= 0) return emptyList()
    if (current.pluginId != BuiltInPlugins.WEBCAMS) {
        return liveNow(limit + 1).filter { it.channel.key != current.key }.take(limit)
    }
    val cameras = channels(ChannelFilter(webcams = true))
    val country = current.countries.firstOrNull()
    val others = cameras.asSequence().filter { it.key != current.key }
    val ordered = if (country == null) others
        else others.filter { country in it.countries } + others.filterNot { country in it.countries }
    return ordered.take(limit).map { LiveNowItem(it) }.toList()
}
