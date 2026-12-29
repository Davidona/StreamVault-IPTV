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
    fun `site names, signs and other spellings are detected`() {
        val names = listOf(
            "VIP \uD83D\uDD1E", "Brazzers", "OnlyFans", "Only Fans 4K", "PORNHUB", "NSFW", "Erotica", "IT | Erotico",
            "Erotiek", "Hot & Sexy", "X-RATED", "Softcore", "FSK 18", "R18", "18禁", "Filmes 18 anos", "Adulti",
            "NL | Volwassen", "Dorcel TV", "Pornografia"
        )

        names.forEach { name ->
            assertWithMessage(name).that(AdultContentNameClassifier.isAdultCategoryName(name)).isTrue()
        }
    }

    @Test
    fun `categories named like those of adult sites are detected`() {
        val names = listOf(
            "Cum Swapping", "CUM SWAPPING", "VOD | Cum-Swapping HD", "Cumshots", "Creampie", "Blow Jobs", "Handjob",
            "Deep Throat", "Titty Fuck", "Anal", "Double Penetration", "Threesome", "Gangbang", "GROUPSEX", "Orgies",
            "Big Boobs", "Big Tits", "Bubble Butts", "BBW", "BDSM", "Femdom", "Fetish", "GILF", "Masturbation",
            "Squirting", "Strap On", "Shemale", "Ladyboys", "Bisexual", "Voyeur", "Swingers", "Nudes", "MOFOS", "JAV",
            "Interracial", "Gonzo", "Amateur", "Facial", "Cum", "ES | Tetonas", "FR - Partouzes", "DE: Titten",
            "RU | Секс", "سكس", "סקס", "無修正", "三级片", "야동"
        )

        names.forEach { name ->
            assertWithMessage(name).that(AdultContentNameClassifier.isAdultCategoryName(name)).isTrue()
        }
    }

    @Test
    fun `Adult Swim is a cartoon channel`() {
        listOf("Adult Swim", "ADULT SWIM", "US | Adult Swim HD", "AdultSwim", "[adult swim]", "24/7 Adult-Swim").forEach {
            assertWithMessage(it).that(AdultContentNameClassifier.isAdultCategoryName(it)).isFalse()
        }
        listOf("Adult Swim XXX", "Adult Swim 18+", "Adult Swim & Adults", "Adult Swimsuit", "Adult Swimming").forEach {
            assertWithMessage(it).that(AdultContentNameClassifier.isAdultCategoryName(it)).isTrue()
        }
    }

    @Test
    fun `ordinary names that look like site categories are not detected`() {
        val names = listOf(
            "Cum Laude", "Magna Cum Laude", "Cum să gătești", "Swap Shop", "Wife Swap", "Document", "Cucumber", "Analysis",
            "Canal+", "Canal Sur", "Analog", "Interracial Romance", "Amateur Boxing", "Gonzo Journalism", "Teens",
            "Ebony Cinema", "Latinas", "Classic", "Compilation", "Bondi Rescue", "Cocktails", "Titanic", "Assassins",
            "Black Cinema", "Asian Drama", "ASIA CAT III", "Japanese Anime", "Romance", "Naked and Afraid", "Hardcore Pawn",
            "Peep Show", "Penthouse", "Nickelodeon", "Dickens", "Scunthorpe", "Sussex", "Music Videos", "Reality"
        )

        names.forEach { name ->
            assertWithMessage(name).that(AdultContentNameClassifier.isAdultCategoryName(name)).isFalse()
        }
    }

    @Test
    fun `titles need an unmistakable word`() {
        listOf("Brazzers - Episode 4", "Some Title XXX", "[18+] Late Night", "\uD83D\uDD1E Clip", "Hentai Vol 2", "Русское порно")
            .forEach { assertWithMessage(it).that(AdultContentNameClassifier.isAdultTitle(it)).isTrue() }
        listOf(
            "Young Adult", "Sex Education", "Sexy Beast", "Gay Purr-ee", "Adult Swim", "18 Again", "Hustlers",
            "Popcorn", "Red Light, Green Light", "", null
        ).forEach { assertWithMessage("$it").that(AdultContentNameClassifier.isAdultTitle(it)).isFalse() }
    }

    @Test
    fun `adult genres are told apart from ordinary ones`() {
        listOf("Adult", "Drama, Erotic", "Comedy / Adult", "Porn").forEach {
            assertWithMessage(it).that(AdultContentNameClassifier.isAdultGenre(it)).isTrue()
        }
        listOf("Young Adult", "Drama, Romance", "Erotic Thriller", "Adult Animation", null).forEach {
            assertWithMessage("$it").that(AdultContentNameClassifier.isAdultGenre(it)).isFalse()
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
