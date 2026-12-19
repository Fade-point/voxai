package com.voxai.local.core.fold

/** Where the main destinations are reached from. */
enum class NavChrome {
    /** Top-corner hamburger on every Fold posture. */
    MENU,
}

/** The hamburger stays in the top corner on the cover and the inner screen. */
object FoldNav {
    fun chrome(decision: FoldDecision): NavChrome {
        return NavChrome.MENU
    }

    fun chrome(widthDp: Int, heightDp: Int, hinge: Hinge?): NavChrome {
        return chrome(FoldLayout.decide(widthDp, heightDp, hinge))
    }
}
