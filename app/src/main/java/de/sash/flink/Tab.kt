package de.sash.flink

import org.mozilla.geckoview.GeckoSession

/**
 * Ein Tab. Die GeckoSession wird erst erzeugt, wenn der Tab zum ersten Mal
 * angezeigt wird – wiederhergestellte Tabs kosten also keinen Akku.
 */
class Tab(var url: String, val private: Boolean = false) {
    var session: GeckoSession? = null
    var title: String = ""
    var parent: Tab? = null          // Tab, aus dem dieser per Link geöffnet wurde
    var canGoBack = false
    var canGoForward = false
    var secure = false
    var desktop = false
    var progress = 100
}
