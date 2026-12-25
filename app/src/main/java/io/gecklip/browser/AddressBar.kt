package io.gecklip.browser

import android.content.Context
import android.net.Uri
import android.os.Build
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import io.gecklip.browser.BrowserTab.Companion.HOME_URL

internal class AddressBar(
    activity: AppCompatActivity,
    private val themedContext: () -> Context,
    private val activeTab: () -> BrowserTab?,
    private val updateIdentity: () -> Unit
) {
    val container: View = activity.findViewById(R.id.addressBar)
    val urlInput: EditText = activity.findViewById(R.id.urlInput)
    private val startSearchView: View = activity.findViewById(R.id.startSearch)
    private val goButton: View = activity.findViewById(R.id.goButton)
    private val clearUrlButton: View = activity.findViewById(R.id.clearUrlButton)
    private val keyboard = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    fun style() {
        val tc = themedContext()
        val secret = activeTab()?.isIncognito == true
        val editing = urlInput.hasFocus()
        val surfaceRes = when {
            editing && secret -> R.drawable.edit_secret
            editing -> R.drawable.edit_address
            secret -> R.drawable.incognito
            else -> R.drawable.bar
        }
        container.background = ContextCompat.getDrawable(tc, surfaceRes)
        val ink = ContextCompat.getColor(tc, R.color.address_ink)
        urlInput.setTextColor(ink)
        urlInput.setHintTextColor(ContextCompat.getColor(tc, R.color.secondary))
        urlInput.setLinkTextColor(ink)
        urlInput.setHighlightColor(ContextCompat.getColor(tc, R.color.selection))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            urlInput.textCursorDrawable?.mutate()?.setTint(ContextCompat.getColor(tc, R.color.accent))
        }
    }

    fun display(url: String) {
        updateIdentity()
        if (urlInput.hasFocus()) return
        if (url == HOME_URL || url.isBlank()) {
            urlInput.setText("")
            return
        }
        if (UrlPolicy.https(url)) {
            val tc = themedContext()
            val stripped = url.removePrefix("https://").removePrefix("HTTPS://")
            val host = Uri.parse(url).host.orEmpty()
            val span = SpannableString(stripped)
            val secondaryColor = ContextCompat.getColor(tc, R.color.secondary)
            val inkColor = ContextCompat.getColor(tc, R.color.address_ink)
            span.setSpan(ForegroundColorSpan(secondaryColor), 0, stripped.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            val hostEnd = stripped.indexOf('/').let { if (it < 0) stripped.length else it }
            if (host.isNotEmpty() && hostEnd > 0) {
                span.setSpan(ForegroundColorSpan(inkColor), 0, hostEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                span.setSpan(StyleSpan(Typeface.BOLD), 0, hostEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            urlInput.setText(span)
            urlInput.setSelection(0)
            return
        }
        urlInput.setText(url)
        urlInput.setSelection(0)
    }

    fun endEditing() {
        if (!urlInput.hasFocus()) return
        keyboard.hideSoftInputFromWindow(urlInput.windowToken, 0)
        urlInput.clearFocus()
    }

    fun bind(
        revealBars: () -> Unit,
        onFocusChanged: () -> Unit,
        submit: () -> Unit
    ) {
        urlInput.setOnFocusChangeListener { _, editing ->
            updateIdentity()
            if (editing) {
                revealBars()
                val full = activeTab()?.url.orEmpty()
                urlInput.setText(if (full == HOME_URL) "" else full)
                urlInput.selectAll()
            } else {
                display(activeTab()?.url.orEmpty())
            }
            style()
            startSearchView.visibility = if (editing) View.GONE else View.VISIBLE
            goButton.visibility = if (editing) View.VISIBLE else View.GONE
            clearUrlButton.visibility = goButton.visibility
            onFocusChanged()
        }
        startSearchView.setOnClickListener {
            urlInput.requestFocus()
            keyboard.showSoftInput(urlInput, 0)
        }
        clearUrlButton.setOnClickListener {
            urlInput.setText("")
            urlInput.requestFocus()
            keyboard.showSoftInput(urlInput, 0)
        }
        goButton.setOnClickListener { submit() }
        urlInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_DONE || enter) {
                submit()
                true
            } else {
                false
            }
        }
        urlInput.setOnKeyListener { _, keyCode, event ->
            if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
                event.action == KeyEvent.ACTION_UP) {
                submit()
                true
            } else {
                false
            }
        }
    }
}
