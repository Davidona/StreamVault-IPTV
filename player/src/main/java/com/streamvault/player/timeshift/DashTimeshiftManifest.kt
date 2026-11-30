package com.streamvault.player.timeshift

import java.io.IOException
import java.net.URI
import java.util.Locale
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** One captured DASH representation: its init segment and the media segments listed right now. */
internal data class DashTimeshiftTrack(
    val representationId: String,
    val bandwidth: Int,
    val initSegmentUrl: String?,
    val mediaSegments: List<RemoteHlsSegment>,
    val language: String? = null,
    val channels: String? = null,
    val label: String? = null
)

internal data class ParsedDashTimeshiftManifest(
    val isDynamic: Boolean,
    val minimumUpdatePeriodMs: Long,
    val video: DashTimeshiftTrack,
    /** The default audio adaptation set, when the manifest has a separate one. */
    val audio: DashTimeshiftTrack?
)

private data class DashTemplate(
    val timescale: Long? = null,
    val duration: Long? = null,
    val startNumber: Long? = null,
    val initialization: String? = null,
    val media: String? = null,
    /** (t, d) pairs; null when this level declares no SegmentTimeline. */
    val timeline: List<Pair<Long, Long>>? = null
) {
    fun inherit(parent: DashTemplate?): DashTemplate = if (parent == null) this else DashTemplate(
        timescale = timescale ?: parent.timescale,
        duration = duration ?: parent.duration,
        startNumber = startNumber ?: parent.startNumber,
        initialization = initialization ?: parent.initialization,
        media = media ?: parent.media,
        timeline = timeline ?: parent.timeline
    )
}

private enum class DashKind { VIDEO, AUDIO, OTHER, UNKNOWN }

private class DashRepresentation(
    val id: String,
    val bandwidth: Int,
    val kind: DashKind,
    val template: DashTemplate?
)

private class DashAdaptationSet(
    var kind: DashKind,
    val language: String?,
    val label: String?,
    var template: DashTemplate? = null,
    var isMainRole: Boolean = false,
    var channels: String? = null,
    val representations: MutableList<DashRepresentation> = mutableListOf()
)

private fun dashKindOf(contentType: String?, mimeType: String?): DashKind {
    val value = (contentType ?: mimeType)?.lowercase(Locale.ROOT) ?: return DashKind.UNKNOWN
    return when {
        value.contains("video") -> DashKind.VIDEO
        value.contains("audio") -> DashKind.AUDIO
        else -> DashKind.OTHER
    }
}

/**
 * Parses a DASH MPD for live rewind: the median-bandwidth video representation (same policy as the
 * HLS variant choice) and, when present, the default audio adaptation set (Role `main`, else the
 * first one) with its median-bandwidth representation. Segments come from SegmentTemplate with a
 * SegmentTimeline, or from a fixed duration and the wall clock. SegmentTemplate fields are inherited
 * Period -> AdaptationSet -> Representation. The last Period with a video adaptation set is used.
 */
internal fun parseDashTimeshiftManifest(
    baseUrl: String,
    rawXml: String,
    nowMs: Long,
    depthMs: Long
): ParsedDashTimeshiftManifest {
    val xpp = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
    xpp.setInput(rawXml.reader())

    var isDynamic = false
    var minimumUpdatePeriodMs = 5_000L
    var availabilityStartTimeMs = 0L
    val periods = mutableListOf<List<DashAdaptationSet>>()

    var periodSets = mutableListOf<DashAdaptationSet>()
    var periodTemplate: DashTemplate? = null
    var adaptation: DashAdaptationSet? = null
    var representationId: String? = null
    var representationBandwidth = 0
    var representationKind = DashKind.UNKNOWN
    var representationTemplate: DashTemplate? = null
    // The SegmentTemplate being read, and the level it belongs to.
    var openTemplate: DashTemplate? = null
    var openTimeline: MutableList<Pair<Long, Long>>? = null

    fun closeTemplate() {
        val template = openTemplate ?: return
        val finished = if (openTimeline != null) template.copy(timeline = openTimeline!!.toList()) else template
        when {
            representationId != null -> representationTemplate = finished
            adaptation != null -> adaptation!!.template = finished
            else -> periodTemplate = finished
        }
        openTemplate = null
        openTimeline = null
    }

    var eventType = xpp.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
            XmlPullParser.START_TAG -> when (xpp.name) {
                "MPD" -> {
                    isDynamic = xpp.getAttributeValue(null, "type")?.equals("dynamic", ignoreCase = true) == true
                    xpp.getAttributeValue(null, "minimumUpdatePeriod")?.let { minimumUpdatePeriodMs = parseDashDuration(it) }
                    xpp.getAttributeValue(null, "availabilityStartTime")?.let { availabilityStartTimeMs = parseDashDateTime(it) }
                }
                "Period" -> {
                    periodSets = mutableListOf()
                    periodTemplate = null
                }
                "AdaptationSet" -> adaptation = DashAdaptationSet(
                    kind = dashKindOf(xpp.getAttributeValue(null, "contentType"), xpp.getAttributeValue(null, "mimeType")),
                    language = xpp.getAttributeValue(null, "lang"),
                    label = xpp.getAttributeValue(null, "label")
                )
                "Role" -> if (adaptation != null && representationId == null &&
                    xpp.getAttributeValue(null, "value").equals("main", ignoreCase = true)
                ) {
                    adaptation!!.isMainRole = true
                }
                "AudioChannelConfiguration" -> adaptation?.let { set ->
                    if (set.channels == null) set.channels = xpp.getAttributeValue(null, "value")
                }
                "Representation" -> if (adaptation != null) {
                    representationId = xpp.getAttributeValue(null, "id") ?: ""
                    representationBandwidth = xpp.getAttributeValue(null, "bandwidth")?.toIntOrNull() ?: 0
                    representationKind = dashKindOf(
                        xpp.getAttributeValue(null, "contentType"),
                        xpp.getAttributeValue(null, "mimeType")
                    )
                    representationTemplate = null
                }
                "SegmentTemplate" -> openTemplate = DashTemplate(
                    timescale = xpp.getAttributeValue(null, "timescale")?.toLongOrNull(),
                    duration = xpp.getAttributeValue(null, "duration")?.toLongOrNull(),
                    startNumber = xpp.getAttributeValue(null, "startNumber")?.toLongOrNull(),
                    initialization = xpp.getAttributeValue(null, "initialization"),
                    media = xpp.getAttributeValue(null, "media")
                )
                "SegmentTimeline" -> if (openTemplate != null) openTimeline = mutableListOf()
                "S" -> openTimeline?.let { timeline ->
                    val t = xpp.getAttributeValue(null, "t")?.toLongOrNull()
                        ?: (timeline.lastOrNull()?.let { it.first + it.second } ?: 0L)
                    val d = xpp.getAttributeValue(null, "d")?.toLongOrNull() ?: 0L
                    val r = xpp.getAttributeValue(null, "r")?.toIntOrNull() ?: 0
                    var current = t
                    repeat(r.coerceAtLeast(0) + 1) {
                        timeline += current to d
                        current += d
                    }
                }
            }
            XmlPullParser.END_TAG -> when (xpp.name) {
                "SegmentTemplate" -> closeTemplate()
                "Representation" -> {
                    val set = adaptation
                    val id = representationId
                    if (set != null && id != null) {
                        if (set.kind == DashKind.UNKNOWN) set.kind = representationKind
                        set.representations += DashRepresentation(id, representationBandwidth, representationKind, representationTemplate)
                    }
                    representationId = null
                    representationTemplate = null
                }
                "AdaptationSet" -> {
                    adaptation?.let { set ->
                        set.template = set.template?.inherit(periodTemplate) ?: periodTemplate
                        periodSets += set
                    }
                    adaptation = null
                }
                "Period" -> periods += periodSets.toList()
            }
        }
        eventType = xpp.next()
    }
    if (periods.isEmpty() && periodSets.isNotEmpty()) periods += periodSets.toList()

    val sets = periods.lastOrNull { period -> period.any { it.kind == DashKind.VIDEO && it.representations.isNotEmpty() } }
        ?: throw IOException("No video representations found in MPD.")
    val videoSet = sets.first { it.kind == DashKind.VIDEO && it.representations.isNotEmpty() }
    val audioSet = sets.filter { it.kind == DashKind.AUDIO && it.representations.isNotEmpty() }
        .let { audioSets -> audioSets.firstOrNull { it.isMainRole } ?: audioSets.firstOrNull() }

    fun track(set: DashAdaptationSet): DashTimeshiftTrack {
        val rep = set.representations.sortedBy { it.bandwidth }[set.representations.size / 2]
        val template = rep.template?.inherit(set.template) ?: set.template ?: DashTemplate()
        return DashTimeshiftTrack(
            representationId = rep.id,
            bandwidth = rep.bandwidth,
            initSegmentUrl = template.initialization?.takeIf { it.isNotEmpty() }
                ?.let { dashFillTemplate(it, rep) }
                ?.let { resolveDashUrl(baseUrl, it) },
            mediaSegments = dashMediaSegments(baseUrl, rep, template, nowMs, availabilityStartTimeMs, depthMs),
            language = set.language,
            channels = set.channels,
            label = set.label
        )
    }

    return ParsedDashTimeshiftManifest(
        isDynamic = isDynamic,
        minimumUpdatePeriodMs = minimumUpdatePeriodMs,
        video = track(videoSet),
        audio = audioSet?.let(::track)
    )
}

private fun dashFillTemplate(template: String, rep: DashRepresentation): String =
    template.replace("\$RepresentationID\$", rep.id).replace("\$Bandwidth\$", rep.bandwidth.toString())

private fun dashMediaSegments(
    baseUrl: String,
    rep: DashRepresentation,
    template: DashTemplate,
    nowMs: Long,
    availabilityStartTimeMs: Long,
    depthMs: Long
): List<RemoteHlsSegment> {
    val media = template.media?.takeIf { it.isNotEmpty() } ?: return emptyList()
    val timescale = template.timescale?.takeIf { it > 0L } ?: 1L
    val startNumber = template.startNumber ?: 1L
    val timeline = template.timeline.orEmpty()
    if (timeline.isNotEmpty()) {
        return timeline.mapIndexed { index, (t, d) ->
            val uri = dashFillTemplate(media, rep)
                .let { substituteDashTemplateIdentifier(it, "Number", startNumber + index) }
                .let { substituteDashTemplateIdentifier(it, "Time", t) }
                .let { resolveDashUrl(baseUrl, it) }
            RemoteHlsSegment(uri = uri, durationMs = d * 1000L / timescale)
        }
    }
    val segmentDuration = template.duration?.takeIf { it > 0L } ?: return emptyList()
    // Fixed-duration mode: the newest number follows from the wall clock and availabilityStartTime.
    val elapsedSecs = ((nowMs - availabilityStartTimeMs) / 1000L).coerceAtLeast(0L)
    val totalSegments = elapsedSecs * timescale / segmentDuration
    val windowSegments = depthMs / 1000L * timescale / segmentDuration + 2L
    val firstNumber = (totalSegments - windowSegments).coerceAtLeast(startNumber)
    if (firstNumber > totalSegments) return emptyList()
    return (firstNumber..totalSegments).map { number ->
        val uri = dashFillTemplate(media, rep)
            .let { substituteDashTemplateIdentifier(it, "Number", number) }
            .let { resolveDashUrl(baseUrl, it) }
        RemoteHlsSegment(uri = uri, durationMs = segmentDuration * 1000L / timescale)
    }
}

private fun resolveDashUrl(baseUrl: String, value: String): String =
    runCatching { URI(baseUrl).resolve(value).toString() }.getOrDefault(value)

/** Parses ISO 8601 durations like `PT2.5S`, `PT1M30S`, `P1DT2H`; 5 s when unparseable. */
internal fun parseDashDuration(value: String): Long {
    val upper = value.uppercase(Locale.ROOT)
    if (!upper.startsWith("P")) return 5_000L
    var ms = 0L
    val afterP = upper.removePrefix("P")
    val (datePart, timePart) = if (afterP.contains('T')) {
        afterP.substringBefore('T') to afterP.substringAfter('T')
    } else {
        afterP to ""
    }
    Regex("""(\d+(?:\.\d+)?)D""").find(datePart)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ms += (it * 86_400_000).toLong() }
    Regex("""(\d+(?:\.\d+)?)H""").find(timePart)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ms += (it * 3_600_000).toLong() }
    Regex("""(\d+(?:\.\d+)?)M""").find(timePart)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ms += (it * 60_000).toLong() }
    Regex("""(\d+(?:\.\d+)?)S""").find(timePart)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ms += (it * 1_000).toLong() }
    return ms.takeIf { it > 0L } ?: 5_000L
}

private fun parseDashDateTime(value: String): Long = runCatching {
    java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli()
}.getOrDefault(0L)

/** First capture pass: only the newest [HLS_FIRST_PASS_TARGET_DURATIONS] segment durations, not the whole window. */
internal fun dashLiveEdgeTail(segments: List<RemoteHlsSegment>): List<RemoteHlsSegment> {
    val longest = segments.maxOfOrNull { it.durationMs } ?: return segments
    val budgetMs = longest * HLS_FIRST_PASS_TARGET_DURATIONS
    val tail = ArrayDeque<RemoteHlsSegment>()
    var accumulated = 0L
    for (segment in segments.asReversed()) {
        if (tail.isNotEmpty() && accumulated + segment.durationMs > budgetMs) break
        tail.addFirst(segment)
        accumulated += segment.durationMs
    }
    return tail.toList()
}

/**
 * Snapshot playlist entries for captured DASH items (init file, media file), in order: an init
 * entry is emitted whenever the init segment changes, then the media segment.
 */
internal fun dashSnapshotPlaylistSegments(
    files: List<Pair<java.io.File?, java.io.File?>>,
    durationsMs: List<Long>
): List<DashSnapshotPlaylistSegment> {
    val segments = mutableListOf<DashSnapshotPlaylistSegment>()
    var lastInit: java.io.File? = null
    files.forEachIndexed { index, (init, media) ->
        if (init != null && init != lastInit) {
            segments += DashSnapshotPlaylistSegment(init.toURI().toString(), 0L, isInit = true)
            lastInit = init
        }
        if (media != null) {
            segments += DashSnapshotPlaylistSegment(media.toURI().toString(), durationsMs[index], isInit = false)
        }
    }
    return segments
}

/** Variant attributes for a DASH snapshot master playlist (no CODECS: Media3 sniffs the fMP4 tracks). */
internal fun dashSnapshotVariantAttributes(
    video: DashTimeshiftTrack,
    audio: DashTimeshiftTrack?
): Map<String, String> =
    mapOf("BANDWIDTH" to (video.bandwidth.toLong() + (audio?.bandwidth ?: 0)).coerceAtLeast(1L).toString())
