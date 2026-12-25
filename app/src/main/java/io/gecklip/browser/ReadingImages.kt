package io.gecklip.browser

import org.json.JSONObject
import org.mozilla.geckoview.WebExtension

internal object ReadingImages {
    fun bind(tab: BrowserTab, extension: WebExtension) {
        if (tab.isIncognito) return
        tab.session.webExtensionController.setMessageDelegate(extension, object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                val sender = port.sender
                val senderDoc = sender.url?.substringBefore('#')
                if (sender.session !== tab.session || !sender.isTopLevel || senderDoc != tab.url.substringBefore('#')) return
                val reading = tab.reading
                val measure: (ImageMark, Int) -> Unit = { mark, attempt ->
                    runCatching { port.postMessage(mark.json().put("attempt", attempt)) }
                }
                reading.measure = measure
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                        if (reading.measure !== measure || senderDoc != tab.url.substringBefore('#') || message !is JSONObject) return
                        val y = message.optInt("y", -1)
                        if (message.has("attempt")) reading.measured(message.optInt("attempt"), y)
                        else ImageMark.parse(message)?.let { reading.capture(it, y) }
                    }
                    override fun onDisconnect(port: WebExtension.Port) {
                        if (reading.measure === measure) reading.measure = null
                    }
                })
            }
        }, "gecklip_reading")
    }
}

internal data class ImageMark(val index: Int, val id: Int, val fraction: Double) {
    fun json() = JSONObject().put("index", index).put("id", id).put("fraction", fraction)

    companion object {
        fun parse(data: JSONObject): ImageMark? {
            val mark = ImageMark(data.optInt("index", -1), data.optInt("id"), data.optDouble("fraction"))
            return mark.takeIf { it.index >= 0 && it.id != 0 && it.fraction in 0.0..1.0 }
        }
    }
}
