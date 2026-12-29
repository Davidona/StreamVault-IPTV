package com.streamvault.data.epg

import java.util.Locale

/**
 * Decides which programmes of an external guide to store. A large merged guide holds more than
 * the import limit, in no useful order, so the guide channels the assigned providers can use are
 * always kept and only [unwantedBudget] programmes of all the others. Smaller guides are stored
 * whole, which lets a guide channel picked by hand show its programmes at once.
 *
 * "Can use" follows [EpgResolutionEngine]: the channel's guide id, its name, or a manual pin.
 */
internal class GuideImportFilter(
    channelEpgIds: Collection<String>,
    channelNames: Collection<String>,
    pinnedXmltvIds: Collection<String>,
    val unwantedBudget: Int = UNWANTED_PROGRAMME_BUDGET
) {
    private val ids = (channelEpgIds + pinnedXmltvIds).mapNotNullTo(HashSet()) { id ->
        id.fold().takeIf(String::isNotEmpty)
    }
    private val names = channelNames.mapNotNullTo(HashSet()) { name ->
        EpgNameNormalizer.normalize(name).takeIf(EpgNameNormalizer::isMatchableKey)
    }
    private val wantedById = HashMap<String, Boolean>()
    private var unwantedKept = 0

    /** True once a programme was left out: the stored guide is not the whole file. */
    var dropped = false
        private set

    fun onChannel(xmltvId: String, displayName: String, otherNames: List<String> = emptyList()) {
        if (xmltvId.fold() in ids || (otherNames + displayName).any { EpgNameNormalizer.normalize(it) in names }) {
            wantedById[xmltvId] = true
        }
    }

    fun keep(xmltvId: String): Boolean {
        // Ids without a <channel> element are stored under their id as the name.
        val wanted = wantedById[xmltvId]
            ?: (xmltvId.fold() in ids || EpgNameNormalizer.normalize(xmltvId) in names)
                .also { wantedById[xmltvId] = it }
        if (wanted) return true
        if (unwantedKept < unwantedBudget) {
            unwantedKept++
            return true
        }
        dropped = true
        return false
    }

    private fun String.fold(): String = trim().lowercase(Locale.ROOT)

    companion object {
        const val UNWANTED_PROGRAMME_BUDGET = 500_000
    }
}
