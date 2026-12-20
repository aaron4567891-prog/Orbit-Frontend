package au.retrocove.frontend

/** Media categories shared by the scrapers. */
object ScraperMediaTypes {
    data class Category(val folder: String, val title: String, val types: List<String>)
    val boxArt3D = Category("3dboxes", "3D box art", listOf("box-3D", "3dbox", "3dboxes", "box3d"))
    val categories = listOf(
        Category("physicalmedia", "Physical media", listOf("support-2D", "physicalmedia")),
        Category("marquees", "Marquees", listOf("wheel-hd", "wheel", "logo", "logos", "marquee")),
        Category("videos", "Videos", listOf("video-normalized", "video", "videos")),
        Category("fanart", "Fan art", listOf("fanart", "heroes")),
        Category("screenshots", "Screenshots", listOf("ss-hd", "ss", "screenshot", "screenshots")),
        Category("covers", "Box art", listOf("box-2D", "boxart", "cover", "grids")),
        boxArt3D,
        Category("manuals", "Manuals", listOf("manuel", "manual", "manuals"))
    )
    /**
     * 3D box art was added after some people had already saved their media types, which left it off for them.
     * Turn it on once; switching it off afterwards is respected.
     */
    fun enableBoxArt3DOnce(context: android.content.Context) {
        val preferences = context.getSharedPreferences("scraper_credentials", 0)
        if (preferences.getBoolean("media.categories.boxArt3DDefault", false)) return
        val saved = preferences.getStringSet("media.categories", null)
        preferences.edit().apply {
            if (saved != null && boxArt3D.folder !in saved) putStringSet("media.categories", saved + boxArt3D.folder)
            putBoolean("media.categories.boxArt3DDefault", true)
        }.apply()
    }
    private fun languageRank(media:ScraperClient.Media,preferredRegion:String,preferredLanguage:String):Int {
        val language=media.language.lowercase(java.util.Locale.ROOT)
        val region=media.region.lowercase(java.util.Locale.ROOT)
        val languagePenalty=when { language==preferredLanguage -> 0;language.isBlank() -> 1;language=="en" -> 20;else -> 40 }
        val regionPenalty=when { region==preferredRegion -> 0;region in listOf("wor","world") -> 1;region=="us" -> 2;region=="eu" -> 3;region.isBlank() || region=="ss" -> 4;else -> 10 }
        return languagePenalty*100+regionPenalty
    }
    fun select(media: List<ScraperClient.Media>, enabled: Set<String>, region:String="us", language:String="en"): List<Pair<Category,ScraperClient.Media>> =
        categories.filter { it.folder in enabled }.mapNotNull { category ->
            media.filter { it.type in category.types }.minWithOrNull(
                compareBy<ScraperClient.Media> { languageRank(it,region,language) }.thenBy { category.types.indexOf(it.type) }
            )?.let { category to it }
        }
}
