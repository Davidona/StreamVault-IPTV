package com.streamvault.data.parser

import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/** True when an XMLTV `lang` attribute matches the device language (e.g. "fr" or "fr-CA"). */
internal fun isPreferredXmltvLang(lang: String?): Boolean {
    val value = lang?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')
        ?.takeIf { it.isNotEmpty() } ?: return false
    val device = Locale.getDefault().language.lowercase(Locale.ROOT)
    if (device.isEmpty()) return false
    return currentLanguageCode(value) == currentLanguageCode(device)
}

/** Android can still report the withdrawn codes for Hebrew, Indonesian and Yiddish; feeds use either. */
private fun currentLanguageCode(code: String): String = when (code) {
    "iw" -> "he"
    "in" -> "id"
    "ji" -> "yi"
    else -> code
}

private fun isValidXmltvProgramme(
    channelId: String?,
    title: String?,
    startTime: Long,
    endTime: Long,
    stopMissing: Boolean
): Boolean {
    return !channelId.isNullOrBlank() &&
        !title.isNullOrBlank() &&
        startTime > 0L &&
        // XMLTV makes `stop` optional; a missing one is inferred later from the next programme.
        (stopMissing || endTime > startTime)
}

/**
 * Non-suspending element handler for [XmltvParser.parseStreamingWithChannels]. It owns the
 * channel/programme parsing state and is fed one XmlPullParser event at a time; completed
 * values are exposed through [takeChannel] and [takeProgramme]. Keeping this out of the suspend
 * loop keeps every method small enough for ART to compile.
 */
internal class XmltvElementReader(
    private val parser: XmlPullParser,
    private val limits: XmltvIngestionLimits,
    private val keepProgramme: ((channelId: String) -> Boolean)?,
    private val parseDate: (String?) -> Long
) {
    // Channel state
    private var inChannel = false
    private var channelId: String? = null
    private val channelDisplayNames = ArrayList<String>(2)
    private var channelIconUrl: String? = null
    private var channelTag: String? = null

    // Programme state
    private var inProgramme = false
    private var programmeDepth = 0
    private var currentChannelId: String? = null
    private var currentTitle: String? = null
    private var currentDescription: String? = null
    private var currentStart: Long = 0
    private var currentEnd: Long = 0
    private var currentStopMissing = false
    private var currentLang: String = ""

    // Multi-language feeds: keep the first title/description unless a later one matches the device language.
    private var pendingTitleLang = ""
    private var pendingDescLang = ""
    private var titleLangPreferred = false
    private var descLangPreferred = false
    private var currentEpisodeSystem: String? = null
    private var pendingEpisodeSystem: String? = null
    private var currentImageUrl: String? = null
    private val currentCategories = mutableListOf<String>()
    private var currentSubtitle: String? = null
    private var currentEpisodeNum: String? = null
    private var currentRating: String? = null
    private var inRating = false
    private var currentTag: String? = null

    /** Number of channels the caller has emitted; checked against [XmltvIngestionLimits.maxChannels]. */
    var channelCount = 0

    // Valid programmes seen before channel filtering; bounded by maxRawProgrammes only.
    private var rawProgrammeCount = 0

    private var completedChannel: XmltvChannel? = null
    private var completedProgramme: XmltvProgramme? = null

    /** Whether the last programme returned by [takeProgramme] had an explicit `stop`. */
    var completedProgrammeHasStop = false
        private set

    fun takeChannel(): XmltvChannel? {
        val result = completedChannel
        completedChannel = null
        return result
    }

    fun takeProgramme(): XmltvProgramme? {
        val result = completedProgramme
        completedProgramme = null
        return result
    }

    fun onEvent(eventType: Int) {
        when (eventType) {
            XmlPullParser.START_TAG -> onStartTag()
            XmlPullParser.TEXT -> onText()
            XmlPullParser.END_TAG -> onEndTag()
        }
    }

    // ---- START_TAG ----

    private fun onStartTag() {
        if (parser.depth > limits.maxXmlDepth) {
            throw XmltvLimitExceeded(XmltvLimitKind.XML_DEPTH, limits.maxXmlDepth.toLong())
        }
        for (index in 0 until parser.attributeCount) {
            requireField(parser.getAttributeValue(index))
        }
        when (parser.name) {
            "channel" -> startChannel()
            "display-name" -> if (inChannel) channelTag = "display-name"
            "icon" -> startIcon()
            "programme" -> startProgramme()
            "title" -> startTitle()
            "sub-title" -> if (inProgramme) currentTag = "sub-title"
            "desc" -> startDesc()
            "episode-num" -> startEpisodeNum()
            "category" -> if (inProgramme) currentTag = "category"
            "rating" -> if (inProgramme) inRating = true
            "value" -> if (inProgramme && inRating) currentTag = "rating"
        }
    }

    private fun startChannel() {
        inChannel = true
        // Ids are matched against playlist tvg-ids, so strip stray whitespace.
        channelId = parser.getAttributeValue(null, "id")?.trim()?.takeIf(String::isNotEmpty)
        channelDisplayNames.clear()
        channelIconUrl = null
    }

    private fun startIcon() {
        if (inChannel) {
            channelIconUrl = parser.getAttributeValue(null, "src")
        } else if (inProgramme && parser.depth == programmeDepth + 1) {
            // Icons inside <rating> or <credits> are badges, not the artwork.
            currentImageUrl = parser.getAttributeValue(null, "src")
        }
    }

    private fun startProgramme() {
        inProgramme = true
        programmeDepth = parser.depth
        currentChannelId = parser.getAttributeValue(null, "channel")?.trim()
        currentStart = parseDate(parser.getAttributeValue(null, "start"))
        currentEnd = parseDate(parser.getAttributeValue(null, "stop"))
        // An unreadable stop is inferred like a missing one.
        currentStopMissing = currentEnd == 0L
        resetProgrammeFields()
    }

    private fun resetProgrammeFields() {
        currentTitle = null
        currentDescription = null
        currentSubtitle = null
        currentEpisodeNum = null
        currentLang = ""
        pendingTitleLang = ""
        pendingDescLang = ""
        titleLangPreferred = false
        descLangPreferred = false
        currentEpisodeSystem = null
        pendingEpisodeSystem = null
        currentImageUrl = null
        currentCategories.clear()
        currentRating = null
        inRating = false
    }

    private fun startTitle() {
        if (inProgramme) {
            pendingTitleLang = parser.getAttributeValue(null, "lang") ?: ""
            currentTag = "title"
        }
    }

    private fun startDesc() {
        if (inProgramme) {
            pendingDescLang = parser.getAttributeValue(null, "lang") ?: ""
            currentTag = "desc"
        }
    }

    private fun startEpisodeNum() {
        if (inProgramme) {
            pendingEpisodeSystem = parser.getAttributeValue(null, "system")?.trim()?.lowercase(Locale.ROOT)
            currentTag = "episode-num"
        }
    }

    // ---- TEXT ----

    private fun onText() {
        requireField(parser.text)
        if (inChannel) {
            if (channelTag == "display-name") addDisplayName()
            channelTag = null
        }
        if (inProgramme) {
            readProgrammeText()
            currentTag = null
        }
    }

    private fun addDisplayName() {
        val name = parser.text?.trim()
        if (!name.isNullOrEmpty() &&
            channelDisplayNames.size < XmltvChannel.MAX_DISPLAY_NAMES &&
            name !in channelDisplayNames
        ) {
            channelDisplayNames += name
        }
    }

    private fun readProgrammeText() {
        when (currentTag) {
            "title" -> readTitle()
            "sub-title" -> currentSubtitle = parser.text?.trim()?.takeIf { it.isNotEmpty() }
            "desc" -> readDescription()
            "episode-num" -> readEpisodeNum()
            "category" -> readCategory()
            "rating" -> currentRating = parser.text?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    private fun readTitle() {
        if (currentTitle == null || (!titleLangPreferred && isPreferredXmltvLang(pendingTitleLang))) {
            currentTitle = parser.text
            currentLang = pendingTitleLang
            titleLangPreferred = isPreferredXmltvLang(pendingTitleLang)
        }
    }

    private fun readDescription() {
        if (currentDescription == null || (!descLangPreferred && isPreferredXmltvLang(pendingDescLang))) {
            currentDescription = parser.text
            descLangPreferred = isPreferredXmltvLang(pendingDescLang)
        }
    }

    private fun readEpisodeNum() {
        val value = parser.text?.trim()?.takeIf { it.isNotEmpty() } ?: return
        // Keep the first value, but prefer a human-readable system over raw xmltv_ns ("0.4.").
        if (currentEpisodeNum == null ||
            (currentEpisodeSystem == "xmltv_ns" && pendingEpisodeSystem != "xmltv_ns")
        ) {
            currentEpisodeNum = value
            currentEpisodeSystem = pendingEpisodeSystem
        }
    }

    private fun readCategory() {
        val category = parser.text?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (currentCategories.size >= limits.maxCategoriesPerProgramme) {
            throw XmltvLimitExceeded(
                XmltvLimitKind.CATEGORIES_PER_PROGRAMME,
                limits.maxCategoriesPerProgramme.toLong()
            )
        }
        currentCategories.add(category)
    }

    // ---- END_TAG ----

    private fun onEndTag() {
        val name = parser.name
        if (name == "channel" && inChannel) endChannel()
        if (name == "rating") inRating = false
        if (name == "programme" && inProgramme) endProgramme()
    }

    private fun endChannel() {
        val id = channelId
        if (id != null) {
            if (channelCount >= limits.maxChannels) {
                throw XmltvLimitExceeded(XmltvLimitKind.CHANNELS, limits.maxChannels.toLong())
            }
            completedChannel = XmltvChannel(
                id = id,
                // A channel without <display-name> is still matchable by id.
                displayName = XmltvChannel.chooseDisplayName(channelDisplayNames) ?: id,
                iconUrl = channelIconUrl,
                displayNames = channelDisplayNames.toList()
            )
        }
        inChannel = false
    }

    private fun endProgramme() {
        val valid = isValidXmltvProgramme(currentChannelId, currentTitle, currentStart, currentEnd, currentStopMissing)
        if (valid) {
            rawProgrammeCount++
            if (rawProgrammeCount > limits.maxRawProgrammes) {
                throw XmltvLimitExceeded(XmltvLimitKind.PROGRAMMES, limits.maxRawProgrammes.toLong())
            }
        }
        if (valid && (keepProgramme == null || keepProgramme.invoke(currentChannelId!!))) {
            completedProgramme = buildProgramme()
            completedProgrammeHasStop = !currentStopMissing
        }
        inProgramme = false
    }

    private fun buildProgramme(): XmltvProgramme {
        val genre = currentCategories.distinct().joinToString(" / ").takeIf { it.isNotBlank() }
        requireField(genre)
        return XmltvProgramme(
            channelId = currentChannelId!!,
            title = currentTitle!!,
            subtitle = currentSubtitle,
            description = currentDescription ?: "",
            startTime = currentStart,
            endTime = currentEnd,
            lang = currentLang,
            rating = currentRating,
            imageUrl = currentImageUrl,
            genre = genre,
            category = currentCategories.firstOrNull(),
            episodeInfo = currentEpisodeNum
        )
    }

    private fun requireField(value: String?) {
        if (value != null && value.length > limits.maxFieldChars) {
            throw XmltvLimitExceeded(XmltvLimitKind.FIELD_LENGTH, limits.maxFieldChars.toLong())
        }
    }
}
