package com.streamvault.data.sync

import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages

/** Encodes a typed sync warning or progress line. The English text stays attached for logs. */
internal fun syncMessage(code: SyncMessageCode, vararg args: Any?): String = SyncMessages.encode(code, *args)

/** Section argument for [syncMessage], from the English label the pipelines use internally. */
internal fun syncSection(label: String): String = SyncMessages.section(label)
