package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class SportsReplayTermsTest {
    @Test
    fun `replay titles in other languages are recognised`() {
        listOf(
            "Bayern vs Dortmund - Wiederholung",
            "PSG vs Lyon (Rediffusion)",
            "Real vs Barça (Diferido)",
            "Milan - Inter in differita",
            "Ajax - PSV (herhaling)",
            "Legia vs Lech - powtórka",
            "Спартак - Зенит. Повтор",
            "Olympiakos vs PAOK (Επανάληψη)",
            "الأهلي ضد الزمالك - إعادة",
            "Galatasaray - Fenerbahçe (Tekrar)",
            "Hajduk - Dinamo, repriza",
            "Slavia - Sparta ze záznamu",
            "曼联对阿森纳重播",
            "巨人対阪神 再放送",
            "Hà Nội vs Viettel (Phát lại)",
            "Persija vs Persib - Siaran Ulang",
        ).forEach { title ->
            assertWithMessage(title).that(SportsReplayTerms.matches(title)).isTrue()
        }
    }

    @Test
    fun `everyday words do not hide a match`() {
        listOf(
            "Steaua vs Dinamo - repriza a doua",
            "Fenerbahçe tekrar sahada: Fenerbahçe vs Beşiktaş",
            "Real Madrid vs Barcelona",
            "Repeticiones FC vs Deportivo",
            "Hà Nội vs Viettel: phạt lại",
        ).forEach { title ->
            assertWithMessage(title).that(SportsReplayTerms.matches(title)).isFalse()
        }
    }
}
