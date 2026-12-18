package com.streamvault.domain.usecase

/**
 * Supplies user-visible names for virtual categories. The app binds a localized implementation;
 * [English] exists for tests and tools without resources.
 */
interface VirtualCategoryLabels {
    fun favorites(): String

    object English : VirtualCategoryLabels {
        override fun favorites(): String = "Favorites"
    }
}
