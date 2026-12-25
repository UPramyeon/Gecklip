package io.gecklip.browser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-scoped controller for Gecko DoH (TRR) and the local authenticated SOCKS5 SNI proxy
 * extension so delegates never retain an Activity reference.
 */
internal object HttpsBypassController {
    private const val KEY_MODE = "https_bypass_mode"
    private const val KEY_PROVIDER = "doh_provider"
    private const val EXT_ID = "sni-proxy@gecklip.local"
    private const val NATIVE_APP = "gecklip_sni_proxy"
    private const val PORT_READY_TIMEOUT_MS = 1500L

    private var sharedProxy: LocalSniProxy? = null
    private var sharedPort: WebExtension.Port? = null

    @Volatile var mode: HttpsBypassMode = HttpsBypassMode.OFF
        private set
    @Volatile var provider: DohProvider = DohProvider.CLOUDFLARE
        private set
    @Volatile private var proxyReady: Boolean = false
    @Volatile private var extEnabled: Boolean = false
    private var onPortReady: (() -> Unit)? = null

    private val messageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            sharedPort = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    pushConfig()
                    firePortReady()
                }
                override fun onDisconnect(port: WebExtension.Port) {
                    if (sharedPort === port) sharedPort = null
                }
            })
            pushConfig()
            firePortReady()
        }
    }

    fun loadPrefs(prefs: SharedPreferences) {
        mode = HttpsBypassMode.fromKey(prefs.getString(KEY_MODE, HttpsBypassMode.OFF.key))
        provider = DohProvider.fromKey(prefs.getString(KEY_PROVIDER, DohProvider.CLOUDFLARE.key))
    }

    fun setMode(prefs: SharedPreferences, chosen: HttpsBypassMode) {
        mode = chosen
        prefs.edit().putString(KEY_MODE, chosen.key).apply()
    }

    fun setProvider(prefs: SharedPreferences, chosen: DohProvider) {
        provider = chosen
        prefs.edit().putString(KEY_PROVIDER, chosen.key).apply()
    }

    fun clearDnsCache() {
        sharedProxy?.clearDnsCache()
    }

    fun clearCallback() {
        onPortReady = null
    }

    fun statusSummary(context: Context): String = when (mode) {
        HttpsBypassMode.OFF -> context.getString(R.string.bypass_off_short)
        HttpsBypassMode.DOH -> context.getString(R.string.bypass_status_doh, provider.shortLabel)
        HttpsBypassMode.SNI -> {
            val active = proxyReady && sharedProxy?.isRunning == true
            val state = context.getString(if (active) R.string.status_active else R.string.status_starting)
            context.getString(R.string.bypass_status_sni, state, provider.shortLabel)
        }
    }

    fun apply(
        context: Context,
        runtime: GeckoRuntime,
        isAlive: () -> Boolean,
        runOnUi: (() -> Unit) -> Unit,
        postDelayed: (Runnable, Long) -> Unit,
        onError: (String) -> Unit,
        onReady: (() -> Unit)? = null
    ) {
        if (mode == HttpsBypassMode.OFF) {
            runtime.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
        } else {
            runtime.settings.setTrustedRecursiveResolverUri(provider.geckoTrrUri)
            runtime.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST)
        }

        if (mode == HttpsBypassMode.SNI) {
            val proxy = sharedProxy ?: LocalSniProxy().also { sharedProxy = it }
            proxy.setDohProvider(provider)
            val started = runCatching { proxy.start() > 0 }.getOrDefault(false)
            if (!started) {
                proxyReady = false
                onError(context.getString(R.string.notice_sni_proxy_failed))
                onReady?.invoke()
                return
            }
            if (extEnabled && proxyReady && sharedPort != null) {
                pushConfig()
                onReady?.invoke()
                return
            }
            syncExtension(runtime, enable = true, isAlive, runOnUi, postDelayed, onReady)
        } else {
            pushConfig(forceDisable = true)
            sharedProxy?.stop()
            proxyReady = false
            if (extEnabled) {
                syncExtension(runtime, enable = false, isAlive, runOnUi, postDelayed, onReady)
            } else {
                onReady?.invoke()
            }
        }
    }

    private fun syncExtension(
        runtime: GeckoRuntime,
        enable: Boolean,
        isAlive: () -> Boolean,
        runOnUi: (() -> Unit) -> Unit,
        postDelayed: (Runnable, Long) -> Unit,
        onReady: (() -> Unit)?
    ) {
        val fired = AtomicBoolean(false)
        fun done() {
            if (fired.compareAndSet(false, true) && isAlive()) {
                runOnUi { onReady?.invoke() }
            }
        }
        proxyReady = false
        val controller = runtime.webExtensionController
        val source = WebExtensionController.EnableSource.USER
        controller.ensureBuiltIn("resource://android/assets/sni_proxy/", EXT_ID)
            .then { ext ->
                if (ext == null) return@then null
                ext.setMessageDelegate(messageDelegate, NATIVE_APP)
                if (ext.metaData.allowedInPrivateBrowsing) GeckoResult.fromValue(ext)
                else controller.setAllowedInPrivateBrowsing(ext, true)
            }.then { ext ->
                if (ext == null) return@then null
                if (ext.metaData.enabled == enable) GeckoResult.fromValue(ext)
                else if (enable) controller.enable(ext, source) else controller.disable(ext, source)
            }.accept({ ext ->
                val enabled = ext != null && ext.metaData.enabled
                extEnabled = enabled
                proxyReady = enable && enabled
                pushConfig()
                if (!enable || !proxyReady || sharedPort != null) {
                    done()
                } else {
                    val readyCb: () -> Unit = { done() }
                    onPortReady = readyCb
                    postDelayed(Runnable {
                        if (onPortReady === readyCb) onPortReady = null
                        done()
                    }, PORT_READY_TIMEOUT_MS)
                }
            }, {
                proxyReady = false
                done()
            })
    }

    private fun firePortReady() {
        val cb = onPortReady ?: return
        onPortReady = null
        cb()
    }

    private fun pushConfig(forceDisable: Boolean = false) {
        val port = sharedPort ?: return
        val proxy = sharedProxy
        val active = !forceDisable && mode == HttpsBypassMode.SNI && proxy != null && proxy.isRunning
        val msg = JSONObject().apply {
            put("enabled", active)
            put("host", "127.0.0.1")
            put("port", if (active) proxy!!.port else 0)
            put("username", if (active) proxy!!.username else "")
            put("password", if (active) proxy!!.password else "")
            put("bypassHosts", JSONArray(DohProvider.bypassHosts))
        }
        runCatching { port.postMessage(msg) }
    }
}
