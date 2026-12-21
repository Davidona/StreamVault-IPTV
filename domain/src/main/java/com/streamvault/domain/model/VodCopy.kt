package com.streamvault.domain.model

/**
 * The same movie or series held by another member of the active combined source.
 * [contentId] is the local row id of that copy, the id its detail page opens with.
 */
data class VodCopy(
    val providerId: Long,
    val providerName: String,
    val contentId: Long
)
