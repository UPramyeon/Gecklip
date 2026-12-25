package io.gecklip.browser

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AlertPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AuthPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BasePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BeforeUnloadPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PopupPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptInstanceDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSession.PromptDelegate.RepostConfirmPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.SharePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.TextPrompt

internal class WebPrompts(
    private val activity: AppCompatActivity,
    private val dialogBuilder: () -> AlertDialog.Builder,
    private val launchFilePicker: (Intent, (Intent?) -> Unit) -> Unit,
    private val shareContent: (title: String?, text: String?, uri: String?) -> Boolean
) {
    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private fun canShow(isCurrent: () -> Boolean): Boolean =
        isCurrent() && !activity.isFinishing && !activity.isDestroyed

    private fun bindDialog(
        prompt: BasePrompt,
        result: GeckoResult<PromptResponse>,
        dialog: AlertDialog,
        onDismissFallback: () -> PromptResponse = { prompt.dismiss() }
    ): ((PromptResponse) -> Unit) {
        var settled = false
        fun finish(response: PromptResponse) {
            if (!settled) {
                settled = true
                if (!prompt.isComplete) result.complete(response)
            }
        }
        dialog.setOnDismissListener { finish(onDismissFallback()) }
        prompt.setDelegate(object : PromptInstanceDelegate {
            override fun onPromptDismiss(p: BasePrompt) {
                if (dialog.isShowing) dialog.dismiss()
            }
        })
        return ::finish
    }

    private fun formatTitle(origin: String, fallback: String): String =
        if (origin.isNotBlank()) "$origin · $fallback" else fallback

    private fun safeMessage(raw: String?): String =
        raw.orEmpty().let { if (it.length > 600) it.take(600) + "…" else it }

    fun createPromptDelegate(
        isCurrent: () -> Boolean,
        canPopup: () -> Boolean,
        pageHost: () -> String
    ): PromptDelegate = object : PromptDelegate {
        override fun onPopupPrompt(
            session: GeckoSession,
            prompt: PopupPrompt
        ): GeckoResult<PromptResponse> {
            val allow = isCurrent() && canPopup()
            return GeckoResult.fromValue(
                prompt.confirm(if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            )
        }

        override fun onAlertPrompt(
            session: GeckoSession,
            prompt: AlertPrompt
        ): GeckoResult<PromptResponse> {
            if (!canShow(isCurrent)) return GeckoResult.fromValue(prompt.dismiss())
            val result = GeckoResult<PromptResponse>()
            lateinit var finish: (PromptResponse) -> Unit
            val dialog = dialogBuilder()
                .setTitle(formatTitle(pageHost(), activity.getString(R.string.prompt_alert)))
                .setMessage(safeMessage(prompt.message))
                .setPositiveButton(R.string.action_ok) { _, _ -> finish(prompt.dismiss()) }
                .create()
            finish = bindDialog(prompt, result, dialog)
            dialog.show()
            return result
        }

        override fun onButtonPrompt(
            session: GeckoSession,
            prompt: ButtonPrompt
        ): GeckoResult<PromptResponse> {
            if (!canShow(isCurrent)) return GeckoResult.fromValue(prompt.dismiss())
            val result = GeckoResult<PromptResponse>()
            lateinit var finish: (PromptResponse) -> Unit
            val dialog = dialogBuilder()
                .setTitle(formatTitle(pageHost(), activity.getString(R.string.prompt_confirm)))
                .setMessage(safeMessage(prompt.message))
                .setPositiveButton(R.string.action_ok) { _, _ -> finish(prompt.confirm(ButtonPrompt.Type.POSITIVE)) }
                .setNegativeButton(R.string.action_cancel) { _, _ -> finish(prompt.confirm(ButtonPrompt.Type.NEGATIVE)) }
                .create()
            finish = bindDialog(prompt, result, dialog)
            dialog.show()
            return result
        }

        override fun onTextPrompt(
            session: GeckoSession,
            prompt: TextPrompt
        ): GeckoResult<PromptResponse> {
            if (!canShow(isCurrent)) return GeckoResult.fromValue(prompt.dismiss())
            val result = GeckoResult<PromptResponse>()
            val input = EditText(activity).apply {
                setText(prompt.defaultValue.orEmpty())
                setSelection(text.length)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            val box = FrameLayout(activity).apply {
                val pad = dp(20)
                setPadding(pad, dp(8), pad, 0)
                addView(input)
            }
            lateinit var finish: (PromptResponse) -> Unit
            val dialog = dialogBuilder()
                .setTitle(formatTitle(pageHost(), activity.getString(R.string.prompt_input)))
                .setMessage(safeMessage(prompt.message))
                .setView(box)
                .setPositiveButton(R.string.action_ok) { _, _ -> finish(prompt.confirm(input.text.toString())) }
                .setNegativeButton(R.string.action_cancel) { _, _ -> finish(prompt.dismiss()) }
                .create()
            finish = bindDialog(prompt, result, dialog)
            dialog.show()
            return result
        }

        override fun onChoicePrompt(
            session: GeckoSession,
            prompt: ChoicePrompt
        ): GeckoResult<PromptResponse> {
            if (!canShow(isCurrent)) return GeckoResult.fromValue(prompt.dismiss())
            val flat = mutableListOf<Pair<String, ChoicePrompt.Choice>>()
            fun collect(items: Array<out ChoicePrompt.Choice>?, prefix: String) {
                if (items == null) return
                for (item in items) {
                    if (item.separator) continue
                    val children = item.items
                    val itemLabel = item.label.orEmpty()
                    if (children != null && children.isNotEmpty()) {
                        val nextPrefix = if (itemLabel.isNotBlank()) "$prefix$itemLabel / " else prefix
                        collect(children, nextPrefix)
                    } else {
                        flat.add(prefix to item)
                    }
                }
            }
            collect(prompt.choices, "")
            if (flat.isEmpty()) return GeckoResult.fromValue(prompt.dismiss())

            val result = GeckoResult<PromptResponse>()
            val choices = flat.map { it.second }
            val labels = flat.map { (prefix, choice) ->
                val text = "$prefix${choice.label.orEmpty()}"
                if (choice.disabled) activity.getString(R.string.prompt_disabled_item, text) else text
            }.toTypedArray()
            val title = prompt.title?.takeIf { it.isNotBlank() }
                ?: prompt.message?.takeIf { it.isNotBlank() }
                ?: activity.getString(R.string.prompt_select_item)

            lateinit var finish: (PromptResponse) -> Unit
            val builder = dialogBuilder().setTitle(title)
            if (prompt.type == ChoicePrompt.Type.MULTIPLE) {
                val checked = BooleanArray(choices.size) { choices[it].selected && !choices[it].disabled }
                builder.setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    if (!choices[which].disabled) checked[which] = isChecked
                }
                builder.setPositiveButton(R.string.action_ok) { _, _ ->
                    val chosen = choices.filterIndexed { idx, c -> checked[idx] && !c.disabled }
                    finish(prompt.confirm(chosen.toTypedArray()))
                }
                builder.setNegativeButton(R.string.action_cancel) { _, _ -> finish(prompt.dismiss()) }
            } else {
                val selectedIdx = choices.indexOfFirst { it.selected && !it.disabled }
                builder.setSingleChoiceItems(labels, selectedIdx) { dlg, which ->
                    val picked = choices[which]
                    if (!picked.disabled) {
                        finish(prompt.confirm(picked))
                        dlg.dismiss()
                    }
                }
                builder.setNegativeButton(R.string.action_cancel) { _, _ -> finish(prompt.dismiss()) }
            }
            val dialog = builder.create()
            finish = bindDialog(prompt, result, dialog)
            dialog.show()
            return result
        }

        override fun onAuthPrompt(
            session: GeckoSession,
            prompt: AuthPrompt
        ): GeckoResult<PromptResponse> {
            val crossOrigin =
                (prompt.authOptions.flags and AuthPrompt.AuthOptions.Flags.CROSS_ORIGIN_SUB_RESOURCE) != 0
            if (crossOrigin || !canShow(isCurrent)) {
                return GeckoResult.fromValue(prompt.dismiss())
            }
            val authHost = prompt.authOptions.uri?.let { Uri.parse(it).host }
                ?.takeIf { it.isNotBlank() } ?: pageHost()
            val result = GeckoResult<PromptResponse>()
            val onlyPassword =
                (prompt.authOptions.flags and AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0
            val container = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                val pad = dp(20)
                setPadding(pad, dp(8), pad, 0)
            }
            val userInput = EditText(activity).apply {
                hint = activity.getString(R.string.prompt_username)
                setText(prompt.authOptions.username.orEmpty())
                isSingleLine = true
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            val passInput = EditText(activity).apply {
                hint = activity.getString(R.string.prompt_password)
                setText(prompt.authOptions.password.orEmpty())
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            if (!onlyPassword) container.addView(userInput)
            container.addView(passInput)

            lateinit var finish: (PromptResponse) -> Unit
            val dialog = dialogBuilder()
                .setTitle(formatTitle(authHost, activity.getString(R.string.prompt_auth_required)))
                .setMessage(safeMessage(prompt.message))
                .setView(container)
                .setPositiveButton(R.string.prompt_sign_in) { _, _ ->
                    val pass = passInput.text.toString()
                    val resp = if (onlyPassword) prompt.confirm(pass)
                    else prompt.confirm(userInput.text.toString(), pass)
                    finish(resp)
                }
                .setNegativeButton(R.string.action_cancel) { _, _ -> finish(prompt.dismiss()) }
                .create()
            finish = bindDialog(prompt, result, dialog)
            dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            dialog.show()
            return result
        }

        override fun onFilePrompt(
            session: GeckoSession,
            prompt: FilePrompt
        ): GeckoResult<PromptResponse> {
            if (!canShow(isCurrent)) return GeckoResult.fromValue(prompt.dismiss())
            val result = GeckoResult<PromptResponse>()
            val mimeList = normalizeMimeTypes(prompt.mimeTypes)
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = if (mimeList.size == 1) mimeList[0] else "*/*"
                if (mimeList.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimeList.toTypedArray())
                if (prompt.type == FilePrompt.Type.MULTIPLE) {
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
            launchFilePicker(intent) { data ->
                if (prompt.isComplete) return@launchFilePicker
                if (data == null) {
                    result.complete(prompt.dismiss())
                    return@launchFilePicker
                }
                val uris = mutableListOf<Uri>()
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i)?.uri?.let { uris.add(it) }
                    }
                } else {
                    data.data?.let { uris.add(it) }
                }
                val response = when {
                    uris.isEmpty() -> prompt.dismiss()
                    prompt.type == FilePrompt.Type.MULTIPLE ->
                        prompt.confirm(activity.applicationContext, uris.toTypedArray())
                    else -> prompt.confirm(activity.applicationContext, uris[0])
                }
                result.complete(response)
            }
            return result
        }

        override fun onBeforeUnloadPrompt(
            session: GeckoSession,
            prompt: BeforeUnloadPrompt
        ): GeckoResult<PromptResponse> {
            if (!canShow(isCurrent)) return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.ALLOW))
            val result = GeckoResult<PromptResponse>()
            lateinit var finish: (PromptResponse) -> Unit
            val dialog = dialogBuilder()
                .setTitle(formatTitle(pageHost(), activity.getString(R.string.prompt_leave_title)))
                .setMessage(R.string.prompt_leave_msg)
                .setPositiveButton(R.string.prompt_leave) { _, _ -> finish(prompt.confirm(AllowOrDeny.ALLOW)) }
                .setNegativeButton(R.string.prompt_stay) { _, _ -> finish(prompt.confirm(AllowOrDeny.DENY)) }
                .create()
            finish = bindDialog(prompt, result, dialog) { prompt.confirm(AllowOrDeny.DENY) }
            dialog.show()
            return result
        }

        override fun onRepostConfirmPrompt(
            session: GeckoSession,
            prompt: RepostConfirmPrompt
        ): GeckoResult<PromptResponse> {
            if (!canShow(isCurrent)) return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
            val result = GeckoResult<PromptResponse>()
            lateinit var finish: (PromptResponse) -> Unit
            val dialog = dialogBuilder()
                .setTitle(formatTitle(pageHost(), activity.getString(R.string.prompt_repost_title)))
                .setMessage(R.string.prompt_repost_msg)
                .setPositiveButton(R.string.prompt_resend) { _, _ -> finish(prompt.confirm(AllowOrDeny.ALLOW)) }
                .setNegativeButton(R.string.action_cancel) { _, _ -> finish(prompt.confirm(AllowOrDeny.DENY)) }
                .create()
            finish = bindDialog(prompt, result, dialog) { prompt.confirm(AllowOrDeny.DENY) }
            dialog.show()
            return result
        }

        override fun onSharePrompt(
            session: GeckoSession,
            prompt: SharePrompt
        ): GeckoResult<PromptResponse> {
            if (!canShow(isCurrent)) return GeckoResult.fromValue(prompt.dismiss())
            val shareUri = prompt.uri?.takeIf { it.isNotBlank() }
            if (shareUri != null && !UrlPolicy.https(shareUri)) {
                return GeckoResult.fromValue(prompt.dismiss())
            }
            val ok = shareContent(prompt.title, prompt.text, shareUri)
            return GeckoResult.fromValue(
                prompt.confirm(if (ok) SharePrompt.Result.SUCCESS else SharePrompt.Result.FAILURE)
            )
        }
    }

    fun createPermissionDelegate(
        isCurrent: () -> Boolean
    ): PermissionDelegate = object : PermissionDelegate {
        override fun onAndroidPermissionsRequest(
            session: GeckoSession,
            permissions: Array<out String>?,
            callback: PermissionDelegate.Callback
        ) {
            callback.reject()
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out PermissionDelegate.MediaSource>?,
            audio: Array<out PermissionDelegate.MediaSource>?,
            callback: PermissionDelegate.MediaCallback
        ) {
            callback.reject()
        }

        override fun onContentPermissionRequest(
            session: GeckoSession,
            perm: ContentPermission
        ): GeckoResult<Int> {
            return when (perm.permission) {
                PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ->
                    GeckoResult.fromValue(ContentPermission.VALUE_ALLOW)

                PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
                PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                PermissionDelegate.PERMISSION_STORAGE_ACCESS -> {
                    if (!canShow(isCurrent)) {
                        return GeckoResult.fromValue(ContentPermission.VALUE_DENY)
                    }
                    val labelRes = when (perm.permission) {
                        PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> R.string.perm_drm
                        PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> R.string.perm_storage
                        else -> R.string.perm_third_party
                    }
                    val host = Uri.parse(perm.uri).host ?: perm.uri
                    val result = GeckoResult<Int>()
                    var settled = false
                    fun finish(value: Int) {
                        if (!settled) {
                            settled = true
                            result.complete(value)
                        }
                    }
                    dialogBuilder()
                        .setTitle(host)
                        .setMessage(labelRes)
                        .setPositiveButton(R.string.action_allow) { _, _ -> finish(ContentPermission.VALUE_ALLOW) }
                        .setNegativeButton(R.string.action_deny) { _, _ -> finish(ContentPermission.VALUE_DENY) }
                        .setOnDismissListener { finish(ContentPermission.VALUE_DENY) }
                        .show()
                    result
                }

                else -> GeckoResult.fromValue(ContentPermission.VALUE_DENY)
            }
        }
    }

    private fun normalizeMimeTypes(rawTypes: Array<String>?): List<String> {
        if (rawTypes == null || rawTypes.isEmpty()) return listOf("*/*")
        val resolved = mutableListOf<String>()
        val map = MimeTypeMap.getSingleton()
        for (raw in rawTypes) {
            val token = raw.trim().lowercase()
            if (token.isEmpty()) continue
            when {
                token == "*/*" -> return listOf("*/*")
                token.contains("/") -> resolved.add(token)
                token.startsWith(".") -> {
                    val mapped = map.getMimeTypeFromExtension(token.substring(1))
                    if (mapped != null) resolved.add(mapped) else return listOf("*/*")
                }
                else -> return listOf("*/*")
            }
        }
        return if (resolved.isEmpty()) listOf("*/*") else resolved.distinct()
    }
}
