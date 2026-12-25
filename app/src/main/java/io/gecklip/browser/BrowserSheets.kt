package io.gecklip.browser

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat

internal data class QuickMenuAction(
    val iconRes: Int,
    val label: String,
    val active: Boolean = false,
    val onClick: () -> Unit
)

internal data class MenuRowAction(
    val iconRes: Int,
    val label: String,
    val badge: String? = null,
    val danger: Boolean = false,
    val onClick: () -> Unit
)

internal data class SheetListEntry(
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
    val onDelete: (() -> Unit)? = null,
    val bindThumbnail: ((ImageView) -> Unit)? = null
)

internal data class SettingsToggleItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val isChecked: () -> Boolean,
    val onToggle: (Boolean) -> Unit
)

internal data class SettingsPickerItem(
    val title: String,
    val subtitle: String = "",
    val currentLabel: () -> String,
    val onPick: (onChanged: () -> Unit) -> Unit
)

internal class BrowserSheets(
    private val activity: AppCompatActivity,
    private val themedContextProvider: () -> Context,
    private val isPrivateScreen: () -> Boolean
) {
    private val screenFlag = WindowManager.LayoutParams.FLAG_SECURE

    internal fun str(id: Int, vararg args: Any): String =
        if (args.isEmpty()) activity.getString(id) else activity.getString(id, *args)

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private fun applySelectableBackground(view: View, ctx: Context) {
        val out = TypedValue()
        if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true) && out.resourceId != 0) {
            view.setBackgroundResource(out.resourceId)
        }
    }

    private fun createSheetDialog(): Dialog {
        return Dialog(activity, R.style.BrowserSheet).apply {
            setCanceledOnTouchOutside(true)
            window?.apply {
                if (isPrivateScreen()) addFlags(screenFlag)
                if (Build.VERSION.SDK_INT >= 31) setHideOverlayWindows(true)
            }
        }
    }

    private fun attachSheetContent(dialog: Dialog, root: View) {
        dialog.setContentView(root)
        dialog.window?.apply {
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun buildSheetShell(
        tc: Context,
        title: String,
        subtitle: String? = null,
        headerActionLabel: String? = null,
        onHeaderAction: (() -> Unit)? = null,
        onClose: () -> Unit
    ): Pair<LinearLayout, LinearLayout> {
        val maxHeight = (activity.resources.displayMetrics.heightPixels * 0.86f).toInt()
        val root = LinearLayout(tc).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(tc, R.drawable.sheet_bg)
            setPadding(0, dp(10), 0, dp(14))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val handle = View(tc).apply {
            background = ContextCompat.getDrawable(tc, R.drawable.sheet_handle)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(10)
            }
        }
        root.addView(handle)

        val header = LinearLayout(tc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(2), dp(10), dp(10))
        }
        val titleCol = LinearLayout(tc).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(tc).apply {
            text = title
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(tc, R.color.input_text))
        })
        if (!subtitle.isNullOrBlank()) {
            titleCol.addView(TextView(tc).apply {
                text = subtitle
                textSize = 12f
                setTextColor(ContextCompat.getColor(tc, R.color.secondary))
            })
        }
        header.addView(titleCol)

        if (!headerActionLabel.isNullOrBlank() && onHeaderAction != null) {
            header.addView(TextView(tc).apply {
                text = headerActionLabel
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(tc, R.color.accent))
                setPadding(dp(12), dp(8), dp(12), dp(8))
                applySelectableBackground(this, tc)
                setOnClickListener { onHeaderAction() }
            })
        }

        header.addView(ImageButton(tc).apply {
            setImageResource(R.drawable.ic_clear)
            contentDescription = str(R.string.action_close)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            applySelectableBackground(this, tc)
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(ContextCompat.getColor(tc, R.color.input_text)))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { onClose() }
        })
        root.addView(header)

        root.addView(View(tc).apply {
            setBackgroundColor(ContextCompat.getColor(tc, R.color.divider))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        val scroll = object : ScrollView(tc) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val capped = MeasureSpec.makeMeasureSpec(maxHeight - dp(80), MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, capped)
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val body = LinearLayout(tc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(6))
        }
        scroll.addView(body)
        root.addView(scroll)
        return root to body
    }

    fun showMenuSheet(
        quickActions: List<QuickMenuAction>,
        primaryRows: List<MenuRowAction>,
        secondaryRows: List<MenuRowAction>
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val tc = themedContextProvider()
        val dialog = createSheetDialog()
        val (root, body) = buildSheetShell(tc, str(R.string.menu_title), onClose = { dialog.dismiss() })

        if (quickActions.isNotEmpty()) {
            val grid = LinearLayout(tc).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            val accentColor = ContextCompat.getColor(tc, R.color.accent)
            val inkColor = ContextCompat.getColor(tc, R.color.input_text)
            for (action in quickActions) {
                val cell = LinearLayout(tc).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = ContextCompat.getDrawable(
                        tc,
                        if (action.active) R.drawable.selected else R.drawable.card_surface
                    )
                    setPadding(dp(6), dp(12), dp(6), dp(10))
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(4)
                        marginEnd = dp(4)
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        action.onClick()
                    }
                }
                val icon = ImageView(tc).apply {
                    setImageResource(action.iconRes)
                    ImageViewCompat.setImageTintList(
                        this,
                        ColorStateList.valueOf(if (action.active) accentColor else inkColor)
                    )
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                }
                val label = TextView(tc).apply {
                    text = action.label
                    textSize = 12f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(if (action.active) accentColor else inkColor)
                    if (action.active) setTypeface(typeface, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                }
                cell.addView(icon)
                cell.addView(label)
                grid.addView(cell)
            }
            body.addView(grid)
        }

        if (primaryRows.isNotEmpty()) {
            body.addView(buildMenuCard(tc, primaryRows, dialog))
        }
        if (secondaryRows.isNotEmpty()) {
            val card = buildMenuCard(tc, secondaryRows, dialog)
            (card.layoutParams as LinearLayout.LayoutParams).topMargin =
                if (primaryRows.isNotEmpty()) dp(10) else 0
            body.addView(card)
        }

        attachSheetContent(dialog, root)
        dialog.show()
    }

    private fun buildMenuCard(tc: Context, rows: List<MenuRowAction>, dialog: Dialog): LinearLayout {
        val card = LinearLayout(tc).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(tc, R.drawable.card_surface)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val inkColor = ContextCompat.getColor(tc, R.color.input_text)
        val dangerColor = ContextCompat.getColor(tc, R.color.danger)
        val secondaryColor = ContextCompat.getColor(tc, R.color.secondary)
        val dividerColor = ContextCompat.getColor(tc, R.color.divider)

        rows.forEachIndexed { idx, row ->
            if (idx > 0) {
                card.addView(View(tc).apply {
                    setBackgroundColor(dividerColor)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        marginStart = dp(48)
                    }
                })
            }
            val item = LinearLayout(tc).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(13), dp(14), dp(13))
                applySelectableBackground(this, tc)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    row.onClick()
                }
            }
            val color = if (row.danger) dangerColor else inkColor
            item.addView(ImageView(tc).apply {
                setImageResource(row.iconRes)
                ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(color))
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(14) }
            })
            item.addView(TextView(tc).apply {
                text = row.label
                textSize = 15f
                setTextColor(color)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            })
            if (!row.badge.isNullOrBlank()) {
                item.addView(TextView(tc).apply {
                    text = row.badge
                    textSize = 12f
                    setTextColor(secondaryColor)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            card.addView(item)
        }
        return card
    }

    fun showSettingsSheet(
        displayToggles: List<SettingsToggleItem>,
        searchEngineProvider: () -> String,
        onPickSearchEngine: (onChanged: () -> Unit) -> Unit,
        privacyToggles: List<SettingsToggleItem>,
        privacyPickers: List<SettingsPickerItem>,
        onClearSiteData: () -> Unit,
        featureToggles: List<SettingsToggleItem>
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = createSheetDialog()
        var currentScroll: ScrollView? = null

        fun render(restoreScrollY: Int = 0) {
            val tc = themedContextProvider()
            val (root, body) = buildSheetShell(
                tc = tc,
                title = str(R.string.settings_title),
                subtitle = str(R.string.settings_subtitle),
                headerActionLabel = str(R.string.action_done),
                onHeaderAction = { dialog.dismiss() },
                onClose = { dialog.dismiss() }
            )
            currentScroll = root.getChildAt(root.childCount - 1) as? ScrollView

            fun addSectionTitle(textValue: String, topDp: Int) {
                body.addView(TextView(tc).apply {
                    text = textValue
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(tc, R.color.accent))
                    setPadding(dp(6), dp(topDp), dp(6), dp(6))
                })
            }

            fun makeCard(): LinearLayout = LinearLayout(tc).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(tc, R.drawable.card_surface)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            fun addDivider(card: LinearLayout) {
                card.addView(View(tc).apply {
                    setBackgroundColor(ContextCompat.getColor(tc, R.color.divider))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        marginStart = dp(16)
                    }
                })
            }

            fun addPickerRow(card: LinearLayout, item: SettingsPickerItem, isFirst: Boolean) {
                if (!isFirst) addDivider(card)
                val badge = TextView(tc).apply {
                    text = item.currentLabel()
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(tc, R.color.accent))
                }
                val row = LinearLayout(tc).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(13), dp(16), dp(13))
                    applySelectableBackground(this, tc)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        item.onPick {
                            badge.text = item.currentLabel()
                        }
                    }
                }
                val col = LinearLayout(tc).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(10)
                    }
                }
                col.addView(TextView(tc).apply {
                    text = item.title
                    textSize = 15f
                    setTextColor(ContextCompat.getColor(tc, R.color.input_text))
                })
                if (item.subtitle.isNotBlank()) {
                    col.addView(TextView(tc).apply {
                        text = item.subtitle
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(tc, R.color.secondary))
                    })
                }
                row.addView(col)
                row.addView(badge)
                card.addView(row)
            }

            fun addSwitchRow(card: LinearLayout, item: SettingsToggleItem, isFirst: Boolean) {
                if (!isFirst) addDivider(card)
                val row = LinearLayout(tc).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(12), dp(14), dp(12))
                    applySelectableBackground(this, tc)
                    isClickable = true
                    isFocusable = true
                }
                val col = LinearLayout(tc).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(10)
                    }
                }
                col.addView(TextView(tc).apply {
                    text = item.title
                    textSize = 15f
                    setTextColor(ContextCompat.getColor(tc, R.color.input_text))
                })
                if (item.subtitle.isNotBlank()) {
                    col.addView(TextView(tc).apply {
                        text = item.subtitle
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(tc, R.color.secondary))
                    })
                }
                val sw = SwitchCompat(tc).apply {
                    showText = false
                    textOn = ""
                    textOff = ""
                    isChecked = item.isChecked()
                    val accent = ContextCompat.getColor(tc, R.color.accent)
                    val muted = ContextCompat.getColor(tc, R.color.secondary)
                    val trackOff = ContextCompat.getColor(tc, R.color.divider)
                    val trackOn = ContextCompat.getColor(tc, R.color.soft)
                    thumbTintList = ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(accent, muted)
                    )
                    trackTintList = ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(trackOn, trackOff)
                    )
                }
                sw.setOnCheckedChangeListener { _, checked ->
                    item.onToggle(checked)
                    if (item.key == "darkMode") {
                        val savedY = currentScroll?.scrollY ?: 0
                        root.post {
                            if (dialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
                                render(savedY)
                            }
                        }
                    }
                }
                row.setOnClickListener { sw.toggle() }
                row.addView(col)
                row.addView(sw)
                card.addView(row)
            }

            addSectionTitle(str(R.string.settings_section_general), 2)
            val displayCard = makeCard()
            displayToggles.forEachIndexed { i, item -> addSwitchRow(displayCard, item, i == 0) }
            addPickerRow(
                displayCard,
                SettingsPickerItem(
                    title = str(R.string.settings_search_engine),
                    currentLabel = searchEngineProvider,
                    onPick = onPickSearchEngine
                ),
                isFirst = displayToggles.isEmpty()
            )
            body.addView(displayCard)

            addSectionTitle(str(R.string.settings_section_privacy), 14)
            val privacyCard = makeCard()
            privacyToggles.forEachIndexed { i, item -> addSwitchRow(privacyCard, item, i == 0) }
            privacyPickers.forEachIndexed { i, item ->
                addPickerRow(privacyCard, item, isFirst = privacyToggles.isEmpty() && i == 0)
            }
            addDivider(privacyCard)
            val clearRow = LinearLayout(tc).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(13), dp(16), dp(13))
                applySelectableBackground(this, tc)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    onClearSiteData()
                }
            }
            clearRow.addView(TextView(tc).apply {
                text = str(R.string.settings_clear_title)
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(tc, R.color.danger))
            })
            clearRow.addView(TextView(tc).apply {
                text = str(R.string.settings_clear_sub)
                textSize = 12f
                setTextColor(ContextCompat.getColor(tc, R.color.secondary))
            })
            privacyCard.addView(clearRow)
            body.addView(privacyCard)

            addSectionTitle(str(R.string.settings_section_features), 14)
            val featureCard = makeCard()
            featureToggles.forEachIndexed { i, item -> addSwitchRow(featureCard, item, i == 0) }
            body.addView(featureCard)

            attachSheetContent(dialog, root)
            if (restoreScrollY > 0) {
                currentScroll?.post { currentScroll?.scrollTo(0, restoreScrollY) }
            }
        }

        render()
        dialog.show()
    }

    fun showListSheet(
        title: String,
        emptyMessage: String,
        entries: List<SheetListEntry>,
        headerActionLabel: String? = null,
        onHeaderAction: ((Dialog) -> Unit)? = null,
        footerActionLabel: String? = null,
        onFooterAction: ((Dialog) -> Unit)? = null,
        onDismiss: (() -> Unit)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val tc = themedContextProvider()
        val dialog = createSheetDialog()
        if (onDismiss != null) dialog.setOnDismissListener { onDismiss() }
        val subtitle = if (entries.isEmpty()) null else activity.resources.getQuantityString(
            R.plurals.badge_items,
            entries.size,
            entries.size
        )
        val (root, body) = buildSheetShell(
            tc = tc,
            title = title,
            subtitle = subtitle,
            headerActionLabel = headerActionLabel,
            onHeaderAction = onHeaderAction?.let { fn -> { fn(dialog) } },
            onClose = { dialog.dismiss() }
        )

        if (entries.isEmpty()) {
            body.addView(TextView(tc).apply {
                text = emptyMessage
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(tc, R.color.secondary))
                setPadding(dp(16), dp(36), dp(16), dp(36))
            })
        } else {
            val card = LinearLayout(tc).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(tc, R.drawable.card_surface)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val inkColor = ContextCompat.getColor(tc, R.color.input_text)
            val secondaryColor = ContextCompat.getColor(tc, R.color.secondary)
            val dividerColor = ContextCompat.getColor(tc, R.color.divider)

            entries.forEachIndexed { idx, entry ->
                if (idx > 0) {
                    card.addView(View(tc).apply {
                        setBackgroundColor(dividerColor)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                            marginStart = dp(16)
                        }
                    })
                }
                val row = LinearLayout(tc).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(11), dp(8), dp(11))
                    applySelectableBackground(this, tc)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        dialog.dismiss()
                        entry.onClick()
                    }
                    if (entry.onDelete != null) {
                        setOnLongClickListener {
                            dialog.dismiss()
                            entry.onDelete.invoke()
                            true
                        }
                    }
                }
                if (entry.bindThumbnail != null) {
                    val thumb = ImageView(tc).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = ContextCompat.getDrawable(tc, R.drawable.bar)
                        clipToOutline = true
                        outlineProvider = object : android.view.ViewOutlineProvider() {
                            override fun getOutline(v: View, outline: android.graphics.Outline) {
                                outline.setRoundRect(0, 0, v.width, v.height, dp(8).toFloat())
                            }
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                            marginEnd = dp(12)
                        }
                    }
                    row.addView(thumb)
                    entry.bindThumbnail.invoke(thumb)
                }
                val textCol = LinearLayout(tc).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                textCol.addView(TextView(tc).apply {
                    text = entry.title
                    textSize = 15f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(inkColor)
                })
                textCol.addView(TextView(tc).apply {
                    text = entry.subtitle
                    textSize = 12f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(secondaryColor)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(2) }
                })
                row.addView(textCol)
                if (entry.onDelete != null) {
                    row.addView(ImageButton(tc).apply {
                        setImageResource(R.drawable.ic_clear)
                        contentDescription = str(R.string.action_delete)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        setPadding(dp(10), dp(10), dp(10), dp(10))
                        applySelectableBackground(this, tc)
                        ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(secondaryColor))
                        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                        setOnClickListener {
                            dialog.dismiss()
                            entry.onDelete.invoke()
                        }
                    })
                }
                card.addView(row)
            }
            body.addView(card)
        }

        if (!footerActionLabel.isNullOrBlank() && onFooterAction != null) {
            body.addView(TextView(tc).apply {
                text = footerActionLabel
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(tc, R.color.accent))
                background = ContextCompat.getDrawable(tc, R.drawable.selected)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
                setOnClickListener { onFooterAction(dialog) }
            })
        }

        attachSheetContent(dialog, root)
        dialog.show()
    }
}
