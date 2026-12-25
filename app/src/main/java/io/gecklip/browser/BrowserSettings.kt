package io.gecklip.browser

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AlertDialog

internal enum class SearchEngine(val key: String, val label: String, val prefix: String) {
    BRAVE("brave", "Brave Search", "https://search.brave.com/search?q="),
    GOOGLE("google", "Google", "https://www.google.com/search?q="),
    NAVER("naver", "Naver", "https://search.naver.com/search.naver?query="),
    DDG("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: BRAVE
    }
}

internal class BrowserSettings(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val secureDialog: () -> AlertDialog.Builder,
    private val notice: (String) -> Unit
) {
    var darkModeEnabled = prefs.getBoolean(KEY_DARK_MODE, false)
        private set
    var desktopModeEnabled = prefs.getBoolean(KEY_DESKTOP_MODE, false)
        private set
    @Volatile var adBlockEnabled = prefs.getBoolean(KEY_AD_BLOCK, true)
        private set
    val autoHideBars get() = prefs.getBoolean("autoHideBars", true)

    var searchEngine = SearchEngine.fromKey(prefs.getString(KEY_SEARCH_ENGINE, null))
        private set

    fun enabled(key: String) = prefs.getBoolean("feature_$key", true)

    private fun feature(key: String, titleRes: Int, subtitleRes: Int, onFeature: (String, Boolean) -> Unit) =
        SettingsToggleItem(key, context.getString(titleRes), context.getString(subtitleRes), { enabled(key) }) { on ->
            prefs.edit().putBoolean("feature_$key", on).apply()
            onFeature(key, on)
        }

    fun show(
        sheets: BrowserSheets,
        onDarkMode: () -> Unit,
        onDesktop: () -> Unit,
        onAdBlock: () -> Unit,
        onAutoHide: (Boolean) -> Unit,
        onFeature: (String, Boolean) -> Unit,
        onSearchChanged: () -> Unit,
        onClear: () -> Unit,
        onBypassChanged: (reload: Boolean) -> Unit
    ) {
        val displayToggles = listOf(
            SettingsToggleItem(
                key = "darkMode",
                title = context.getString(R.string.settings_dark_mode),
                subtitle = context.getString(R.string.settings_dark_mode_sub),
                isChecked = { darkModeEnabled },
                onToggle = { on ->
                    if (on != darkModeEnabled) {
                        darkModeEnabled = on
                        prefs.edit().putBoolean(KEY_DARK_MODE, on).apply()
                        onDarkMode()
                    }
                }
            ),
            SettingsToggleItem(
                key = "desktop",
                title = context.getString(R.string.settings_desktop_mode),
                subtitle = context.getString(R.string.settings_desktop_mode_sub),
                isChecked = { desktopModeEnabled },
                onToggle = { on ->
                    if (on != desktopModeEnabled) {
                        desktopModeEnabled = on
                        prefs.edit().putBoolean(KEY_DESKTOP_MODE, on).apply()
                        onDesktop()
                    }
                }
            ),
            SettingsToggleItem(
                key = "autoHide",
                title = context.getString(R.string.settings_auto_hide),
                subtitle = context.getString(R.string.settings_auto_hide_sub),
                isChecked = { autoHideBars },
                onToggle = { on ->
                    prefs.edit().putBoolean("autoHideBars", on).apply()
                    onAutoHide(on)
                }
            )
        )

        val privacyToggles = listOf(
            SettingsToggleItem(
                key = "adBlock",
                title = context.getString(R.string.settings_ad_block),
                subtitle = context.getString(R.string.settings_ad_block_sub),
                isChecked = { adBlockEnabled },
                onToggle = { on ->
                    if (on != adBlockEnabled) {
                        adBlockEnabled = on
                        prefs.edit().putBoolean(KEY_AD_BLOCK, on).apply()
                        onAdBlock()
                    }
                }
            )
        )

        val privacyPickers = listOf(
            SettingsPickerItem(
                title = context.getString(R.string.settings_https_bypass),
                subtitle = context.getString(R.string.settings_https_bypass_sub),
                currentLabel = { context.getString(HttpsBypassController.mode.shortLabelRes) },
                onPick = { onChanged -> showHttpsBypassDialog(onChanged, onBypassChanged) }
            ),
            SettingsPickerItem(
                title = context.getString(R.string.settings_doh_provider),
                subtitle = context.getString(R.string.settings_doh_provider_sub),
                currentLabel = { HttpsBypassController.provider.shortLabel },
                onPick = { onChanged -> showDohProviderDialog(onChanged, onBypassChanged) }
            )
        )

        val featureToggles = listOf(
            feature("seek", R.string.settings_feature_seek, R.string.settings_feature_seek_sub, onFeature),
            feature("levels", R.string.settings_feature_levels, R.string.settings_feature_levels_sub, onFeature),
            feature("pip", R.string.settings_feature_pip, R.string.settings_feature_pip_sub, onFeature),
            feature("resume", R.string.settings_feature_resume, R.string.settings_feature_resume_sub, onFeature),
            feature("undo", R.string.settings_feature_undo, R.string.settings_feature_undo_sub, onFeature),
            feature("swipe", R.string.settings_feature_swipe, R.string.settings_feature_swipe_sub, onFeature),
            feature("idle", R.string.settings_feature_idle, R.string.settings_feature_idle_sub, onFeature),
            feature("popupRules", R.string.settings_feature_popup_rules, R.string.settings_feature_popup_rules_sub, onFeature)
        )
        sheets.showSettingsSheet(
            displayToggles = displayToggles,
            searchEngineProvider = { searchEngine.label },
            onPickSearchEngine = { onChanged -> showSearchEngineDialog(onChanged, onSearchChanged) },
            privacyToggles = privacyToggles,
            privacyPickers = privacyPickers,
            onClearSiteData = { confirmClear(onClear) },
            featureToggles = featureToggles
        )
    }

    private fun confirmClear(clearSites: () -> Unit) {
        secureDialog().setTitle(R.string.settings_clear_confirm_title)
            .setMessage(R.string.settings_clear_confirm_msg)
            .setPositiveButton(R.string.settings_clear_confirm_btn) { _, _ -> clearSites() }
            .setNegativeButton(R.string.action_cancel, null).show()
    }

    private fun showHttpsBypassDialog(onChanged: () -> Unit, onBypassChanged: (Boolean) -> Unit) {
        val modes = HttpsBypassMode.values()
        val labels = modes.map { context.getString(it.labelRes) }.toTypedArray()
        val checked = modes.indexOf(HttpsBypassController.mode).coerceAtLeast(0)
        secureDialog()
            .setTitle(R.string.settings_bypass_dialog_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val chosen = modes[which]
                if (HttpsBypassController.mode != chosen) {
                    HttpsBypassController.setMode(prefs, chosen)
                    onChanged()
                    notice(context.getString(R.string.notice_bypass_changed, context.getString(chosen.shortLabelRes)))
                    onBypassChanged(true)
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showDohProviderDialog(onChanged: () -> Unit, onBypassChanged: (Boolean) -> Unit) {
        val providers = DohProvider.values()
        val labels = providers.map { it.label }.toTypedArray()
        val checked = providers.indexOf(HttpsBypassController.provider).coerceAtLeast(0)
        secureDialog()
            .setTitle(R.string.settings_doh_dialog_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val chosen = providers[which]
                if (HttpsBypassController.provider != chosen) {
                    HttpsBypassController.setProvider(prefs, chosen)
                    if (HttpsBypassController.mode != HttpsBypassMode.OFF) onBypassChanged(false)
                    onChanged()
                    notice(context.getString(R.string.notice_doh_changed, chosen.shortLabel))
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showSearchEngineDialog(onChanged: () -> Unit, onSearchChanged: () -> Unit) {
        val names = SearchEngine.entries.map { it.label }.toTypedArray()
        val checked = searchEngine.ordinal
        secureDialog()
            .setTitle(R.string.settings_search_engine)
            .setSingleChoiceItems(names, checked) { dialog, which ->
                searchEngine = SearchEngine.entries[which]
                prefs.edit().putString(KEY_SEARCH_ENGINE, searchEngine.key).apply()
                onSearchChanged()
                onChanged()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    companion object {
        private const val KEY_AD_BLOCK = "ad_block_enabled"
        private const val KEY_DARK_MODE = "dark_mode_enabled"
        private const val KEY_DESKTOP_MODE = "desktop_mode_enabled"
        private const val KEY_SEARCH_ENGINE = "search_engine_key"
    }
}
