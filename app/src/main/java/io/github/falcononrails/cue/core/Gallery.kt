package io.github.falcononrails.cue.core

/** A picture strip on a page isn't enough evidence to reinterpret "next" or "scroll". */
internal object Gallery {
    private val viewerRole = Regex("""(?:^|_)(?:lightbox|gallery|photos?|images?|pictures?|media)(?:_|$)""")
    private val openThen = Regex("""^(?:tap(?: on)?|click(?: on)?|open|select|show me) (.+?) (?:and then|and|then) (.+)$""")
    private val relative = Regex("""^(?:(?:go|scroll|swipe) to |show me )?(?:the )?(next|previous)(?: (?:one|photo|picture|image|slide))?(?: again)?$""")
    private val advance = Regex("""^(?:(?:another|a new|one more) )?(?:scroll|swipe)(?: again| once more| a little| a bit)?$""")

    fun pager(screen: UiSnapshot): UiNode? {
        if (screen.packageName.isBlank()) return null
        return screen.nodes.singleOrNull { node ->
            node.packageName == screen.packageName && node.enabled && node.scrollable && node.horizontalScroll &&
                node.width() >= screen.screenWidth * 0.75f && node.height() >= screen.screenHeight * 0.6f &&
                (viewerRole.containsMatchIn(node.viewId.substringAfterLast('/').lowercase()) ||
                    "photo" in ContentTarget.mediaKey(node.displayLabel()).split(' ') ||
                    screen.nodes.any { image ->
                        image.packageName == screen.packageName && image.className.endsWith("ImageView") &&
                            image.width() >= screen.screenWidth * 0.7f && image.height() >= screen.screenHeight * 0.5f
                    })
        }
    }

    private fun movement(text: String): ScrollDirection? {
        if (advance.matches(text)) return ScrollDirection.RIGHT
        relative.matchEntire(text)?.let {
            return if (it.groupValues[1] == "next") ScrollDirection.RIGHT else ScrollDirection.LEFT
        }
        return FastPathRouter.matchScroll(text)?.direction?.takeIf {
            it == ScrollDirection.LEFT || it == ScrollDirection.RIGHT
        }
    }

    fun parse(text: String, screen: () -> UiSnapshot): SpokenTask? {
        val compound = openThen.matchEntire(text)
        val direction = movement(compound?.groupValues?.get(2) ?: text) ?: return null
        if (compound == null) {
            return if (pager(screen()) != null) SpokenTask.BrowsePhotos(null, direction) else null
        }
        val subject = compound.groupValues[1].removePrefix("the ")
        val words = ContentTarget.mediaKey(subject).split(' ')
        if ("photo" !in words) return null
        val initial = screen()
        val missing = SpokenTask.Clarify("I couldn't find that photo here.")
        if (pager(initial) != null) return missing
        val target = ContentTarget.preview(subject, initial) ?: return missing
        return SpokenTask.BrowsePhotos(target, direction)
    }
}
