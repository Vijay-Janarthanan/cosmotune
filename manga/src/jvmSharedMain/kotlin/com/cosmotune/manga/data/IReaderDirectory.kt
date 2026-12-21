package com.cosmotune.manga.data

/**
 * Metadata snapshot from https://ireaderorg.netlify.app/sources (IReaderorg/IReader-extensions,
 * repo/index.min.json). Only the package ID, display name and language are used. No remote code,
 * credentials or website addresses are taken from an extension or from a restored backup.
 */
internal object IReaderDirectory {
    const val KIND = "ireader"
    const val WEBSITE = "https://ireaderorg.netlify.app/sources"

    class Entry(val pkg: String, val name: String, val language: String) {
        val id = "$KIND:$pkg"
        val profile = IReaderSite.entries.firstOrNull { it.pkg == pkg }
        val compatible get() = profile != null
        fun config() = MangaSourceConfig(id, KIND, name, language, requireNotNull(profile).origin)
    }

    private fun entry(pkg: String, name: String): Entry {
        val language = when (val tag = pkg.substringAfterLast('.')) {
            "tu" -> "tr"
            "in" -> "id"
            "cn" -> "zh"
            else -> tag
        }
        return Entry("ireader.$pkg", name, language)
    }

    // Omit flagged adult packages. Two versions of Novel4Up share a display name and language.
    val all = listOf(
        entry("aixdzs.cn", "Aixdzs"),
        entry("allnovelfull.en", "AllNovelFull"),
        entry("armtl.armtl.ar", "Armtl"),
        entry("arnovel.arnovel.ar", "ArNovel"),
        entry("azora.azora.ar", "Azora"),
        entry("bestlightnovel.en", "BestLightNovel"),
        entry("boxnovelcom.en", "BoxNovelCom"),
        entry("chireads.fr", "Chireads"),
        entry("clicknovel.clicknovel.en", "ClickNovel"),
        entry("comrademao.en", "Comrademao"),
        entry("coolnovel.en", "CoolNovel"),
        entry("cratenovel.cratenovel.en", "CrateNovel"),
        entry("daonovel.en", "DaoNovel"),
        entry("dreambigtl.en", "DreamBigTL"),
        entry("fanmtl.en", "fanmtl"),
        entry("fastnovel.en", "FastNovel"),
        entry("fenrir.en", "Fenrir"),
        entry("fictionzone.en", "FictionZone"),
        entry("firstkissnovel.firstkissnovel.en", "FirstKissNovel"),
        entry("freenovel.freenovel.en", "Freenovel"),
        entry("freewebnovel.en", "FreeWebNovel"),
        entry("genesistranslator.en", "GenesisTranslator"),
        entry("hizomanga.hizomanga.ar", "HizoManga"),
        entry("indowebnovel.in", "IndoWebNovel"),
        entry("kissnovellove.en", "KissNovelLove"),
        entry("kolnovel.ar", "KolNovel"),
        entry("koreanonline.en", "KoreanOnline"),
        entry("libread.en", "LibRead"),
        entry("lightnovelheaven.lightnovelheaven.en", "LightNovelHeaven"),
        entry("lightnovelpub.en", "LightNovelPub"),
        entry("lightnovelreader.en", "LightNovelReader"),
        entry("lightnovelsme.en", "LightNovelsMe"),
        entry("lnmtl.en", "LnMtl"),
        entry("lunarletters.lunarletters.en", "LunarLetters"),
        entry("meionovel.meionovel.in", "MeioNovel"),
        entry("morenovel.morenovel.in", "MoreNovel"),
        entry("mostnovel.en", "MostNovel"),
        entry("mtlnation.en", "MtlNation"),
        entry("mtlnovelclub.mtlnovelclub.en", "MTLNovelClub"),
        entry("mtlnovelen.mtlnovelen.en", "MtlNovelEn"),
        entry("mtlnoveles.mtlnoveles.es", "MtlNovelEs"),
        entry("mtlnovelfr.mtlnovelfr.fr", "MtlNovelFr"),
        entry("mtlnovelin.mtlnovelin.in", "MtlNovelIn"),
        entry("mysticalseries.mysticalseries.en", "MysticalSeries"),
        entry("neosekaitranslations.neosekaitranslations.en", "Neosekaitranslations"),
        entry("novel4up.novel4up.ar", "Novel4Up"),
        entry("novelmultiverse.novelmultiverse.en", "NovelMultiverse"),
        entry("noveltranslate.noveltranslate.en", "NovelTranslate"),
        entry("readwebnovels.readwebnovels.en", "ReadWebNovels"),
        entry("sleepytranslations.sleepytranslations.en", "SleepyTranslations"),
        entry("sonicmtl.sonicmtl.en", "SonicMTL"),
        entry("turkcelightnovels.turkcelightnovels.tu", "TurkceLightNovels"),
        entry("webnovellover.webnovelover.en", "WebNovelLover"),
        entry("webnovelpub.webnovelpub.en", "WebNovelPub"),
        entry("zinnovel.zinnovel.en", "Zinnovel"),
        entry("ltnovel.ltnovel.en", "Ltnovel"),
        entry("mylovenovel.en", "MyLoveNovel"),
        entry("novel4up.ar", "Novel4Up"),
        entry("novelbuddy.en", "Novelbuddy"),
        entry("noveldeglace.fr", "NovelDeGlace"),
        entry("novelfire.en", "Novelfire"),
        entry("novelfull.en", "NovelFull"),
        entry("novelfullme.en", "NovelFullMe"),
        entry("novelhall.en", "NovelHall"),
        entry("novelmt.novelmt.en", "Novelmt"),
        entry("novelonline.en", "NovelOnline"),
        entry("novelowlcom.en", "NovelOwlCom"),
        entry("novelparadise.ar", "NovelParadise"),
        entry("novelscafes.en", "NovelsCafes"),
        entry("novelsemperor.en", "NovelsEmperor"),
        entry("novelstic.en", "NovelStic"),
        entry("noveltop1net.en", "NovelTop1Net"),
        entry("novelupdates.en", "NovelUpdates"),
        entry("pandanovel.en", "PandaNovel"),
        entry("pawread.en", "Pawread"),
        entry("qidianundergrond.en", "QidianUndergrond"),
        entry("ranobes.en", "Ranobes"),
        entry("readmtl.en", "ReadMtl"),
        entry("realmnovel.ar", "Realmnovel"),
        entry("realwebnovel.en", "RealWebNovel"),
        entry("reaperscans.en", "ReaperScans"),
        entry("rewayatfans.ar", "Rewayatfans"),
        entry("riwyat.ar", "Riwyat"),
        entry("royalroad.en", "RoyalRoad"),
        entry("scribblehub.en", "ScribbleHub"),
        entry("skynovel.skynovel.en", "SkyNovel"),
        entry("storyseedling.en", "StorySeedling"),
        entry("sunovels.ar", "Sunovels"),
        entry("teamxnovel.ar", "Teamxnovel"),
        entry("uptvs.fa", "Uptvs"),
        entry("webnovelcom.en", "WebNovelCom"),
        entry("webnovelsite.en", "WebNovelSite"),
        entry("wnmtl.en", "Wnmtl"),
        entry("wuxiaworld.en", "Wuxiaworld"),
        entry("wuxiaworldsite.en", "WuxiaWorldSite"),
        entry("wuxiaworldsiteco.en", "WuxiaWorldSiteco"),
    ).filterNot { MangaSourcePolicy.blocked(it.pkg, it.name) }.distinctBy { it.name to it.language }
    val supported = all.filter { it.compatible }
    val descriptors = supported.map { MangaSourceDescriptor(it.id, it.name, it.language, KIND) }
    fun entry(id: String): Entry = requireNotNull(supported.find { it.id == id }) { "Unsupported iReader source" }
}

/** Keep saved books, downloads and progress on removal. Only contact a site on an explicit Add. */
internal suspend fun MangaRepository.setIReaderProvider(entry: IReaderDirectory.Entry, enable: Boolean) {
    val config = entry.config()
    if (enable) {
        val source = IReaderSource(config, context.httpClient)
        check(source.browse().books.isNotEmpty()) { "No public titles found." }
    }
    store.update { previous ->
        val other = previous.sources.filterNot { it.id == entry.id }
        previous.copy(sources = if (enable) other + config else other,
            pinnedSources = if (enable) previous.pinnedSources else previous.pinnedSources - entry.id)
    }
    invalidateSource(entry.id)
}
