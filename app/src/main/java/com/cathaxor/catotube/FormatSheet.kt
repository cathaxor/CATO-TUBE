package com.cathaxor.catotube

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView

internal class FormatSheet(
    private val activity: MainActivity,
    private val result: MediaResult,
    private val download: (Variant) -> Unit,
    private val play: (Variant) -> Unit,
) {
    private enum class Kind(val label: String, val tone: UiTone) {
        VIDEO("Video", UiTone.CORAL), AUDIO("Audio", UiTone.GOLD)
    }

    private val groups = result.variants.groupBy { if (it.mime.startsWith("audio/")) Kind.AUDIO else Kind.VIDEO }
    private var kind = Kind.entries.first { it in groups }
    private var selected = defaultFormat()

    fun show() = with(activity) {
        val dialog = Dialog(activity)
        val root = column().apply {
            setPadding(dp(10), 0, dp(10), dp(12))
        }
        val sheet = card().apply {
            background = shape(panel, 28, outline)
            setPadding(dp(13), dp(13), dp(13), dp(14))
        }
        root.addView(sheet, -1, -2)
        val formats = column()
        val filters = row()
        val actions = row()
        val heading = row()
        val hint = text("", 13, muted)
        val scroll = ScrollView(activity).apply {
            isFillViewport = false
            addView(formats)
        }

        fun refreshActions() {
            val canPlay = selected.playable && (!selected.stream || adaptivePlayback || selected.extension == "m3u8")
            actions.removeAllViews()
            if (canPlay) actions.addView(toneButton("Preview", UiTone.BLUE) {
                dialog.dismiss()
                play(selected)
            }, weight())
            if (!selected.stream) actions.addView(toneButton("Download", kind.tone, true) {
                dialog.dismiss()
                download(selected)
            }, weight().apply { if (canPlay) marginStart = dp(8) })
            hint.text = if (selected.stream && !canPlay) "DASH playback is available in CATO-TUBE Full." else ""
            hint.visibility = if (hint.text.isEmpty()) View.GONE else View.VISIBLE
        }

        fun refreshRows() {
            formats.removeAllViews()
            val choices = choices()
            val maximum = (resources.configuration.screenHeightDp * 0.31f).toInt().coerceIn(85, 290)
            scroll.layoutParams = LinearLayout.LayoutParams(-1, dp(minOf(maximum, choices.size * 67 + 6))).apply {
                topMargin = dp(9)
            }
            val rows = choices.map { format ->
                val checked = RadioButton(activity).apply {
                    isClickable = false
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    buttonTintList = ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(toneColor(kind.tone), muted)
                    )
                }
                val option = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(60)
                    setPadding(dp(11), dp(8), dp(4), dp(8))
                    isFocusable = true
                    addView(column().apply {
                        addView(text(format.label.removePrefix("${kind.label} · "), 15, ink, true))
                        val detail = listOf(
                            format.dimensions,
                            format.codec,
                            when {
                                format.stream -> "Playback only"
                                format.audioUrl != null -> "Video + audio"
                                else -> ""
                            }
                        ).filter(String::isNotEmpty).joinToString(" · ")
                        if (detail.isNotEmpty()) addView(text(detail, 12, muted).withTop(2))
                    }, weight())
                    addView(checked, dp(38), -2)
                }
                formats.addView(option.withTop(6))
                Triple(format, option, checked)
            }
            fun updateSelection() {
                for ((format, option, checked) in rows) {
                    val isSelected = format == selected
                    option.isSelected = isSelected
                    checked.isChecked = isSelected
                    option.background = surface(
                        if (isSelected) toneBackground(kind.tone) else backdrop, 17,
                        if (isSelected) toneColor(kind.tone) else outline
                    )
                }
                refreshActions()
            }
            for ((format, option) in rows) option.setOnClickListener {
                selected = format
                updateSelection()
            }
            updateSelection()
            scroll.scrollTo(0, 0)
        }

        fun refreshFilters() {
            heading.background = if (kind == Kind.VIDEO)
                banner(0xFF73275E.toInt(), 0xFFA63152.toInt(), 0xFFA53A4D.toInt())
            else banner(0xFF6A3715.toInt(), 0xFF944D22.toInt(), 0xFF7A3063.toInt())
            filters.removeAllViews()
            for (group in Kind.entries.filter(groups::containsKey)) {
                if (filters.childCount != 0) filters.addView(View(activity), dp(7), 0)
                filters.addView(chip(group.label, group == kind, group.tone) {
                    if (group != kind) {
                        kind = group
                        selected = defaultFormat()
                        refreshFilters()
                        refreshRows()
                    }
                }, weight())
            }
        }

        sheet.addView(heading.apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(5), dp(10))
            addView(iconTile("Downloads", UiTone.GOLD, solid = true), dp(38), dp(38))
            addView(column().apply {
                addView(text("Choose format", 21, Color.WHITE, true))
                addView(text(result.title, 13, 0xFFFFE2EB.toInt()).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }.withTop(3))
            }, weight().apply { marginStart = dp(11) })
            addView(button("×") { dialog.dismiss() }.apply {
                contentDescription = "Close format picker"
                textSize = 23f
                setTextColor(Color.WHITE)
            }, dp(48), -2)
        })
        if (groups.size > 1) sheet.addView(filters.withTop(13))
        sheet.addView(scroll.withTop(8))
        sheet.addView(hint.withTop(6))
        sheet.addView(actions.withTop(12))
        refreshFilters()
        refreshRows()
        dialog.setContentView(root)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            val width = if (resources.configuration.screenWidthDp >= 570) dp(530) else -1
            setLayout(width, -2)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.54f)
        }
    }

    private fun choices() = groups.getValue(kind)
    private fun defaultFormat() = choices().firstOrNull { !it.stream } ?: choices().first()
}
