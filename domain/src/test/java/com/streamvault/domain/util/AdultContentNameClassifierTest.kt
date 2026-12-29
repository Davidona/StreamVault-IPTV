package com.streamvault.domain.util

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class AdultContentNameClassifierTest {
    @Test
    fun `adult categories are detected in the shipped languages`() {
        val names = listOf(
            "Взрослые", "RU | ДЛЯ ВЗРОСЛЫХ", "Дорослі", "Филми за възрастни", "للكبار", "AR | أفلام إباحية",
            "بزرگسالان", "סרטים למבוגרים", "Ταινίες Ενηλίκων", "ΕΝΉΛΙΚΕΣ", "वयस्क", "หนังผู้ใหญ่",
            "成人", "成人频道", "アダルト映画", "성인영화", "TR | YETİŞKİN", "FELNŐTT", "Dla Dorosłych",
            "Phim người lớn", "För vuxna", "Pro dospělé", "XXX", "FR: Adultes", "成人sex"
        )

        names.forEach { name ->
            assertWithMessage(name).that(AdultContentNameClassifier.isAdultCategoryName(name)).isTrue()
        }
    }

    @Test
    fun `ordinary names are not detected`() {
        val names = listOf(
            "Дети", "Взрослая жизнь", "Новости", "Спорт для всей семьи", "أفلام الأطفال", "الأخبار",
            "ילדים", "כללי", "Παιδικά", "Ερωτικά τραγούδια", "बच्चे", "ผู้ใหญ่บ้าน", "儿童", "长大成人记",
            "성인식", "Felnőttképzés", "Kids", "Essex", "Young Sheldon", "Documentaries", "Do dorosłości"
        )

        names.forEach { name ->
            assertWithMessage(name).that(AdultContentNameClassifier.isAdultCategoryName(name)).isFalse()
        }
    }
}
