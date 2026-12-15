package com.yegorkapomidorka.headswap.quran

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.quran.MushafPick.Tab

/**
 * HOG (ADR 0082): панель выбора поверх страницы мусхафа - сура / джуз / страница или чтец. Сетка крупных кнопок,
 * экраны листаются кнопками ▲▼ (без мелкой прокрутки на ходу). Состояние - вкладка и экран; данные - [MushafPick].
 * Панель только рисует и сообщает выбор: что делать с ним, решает [MushafActivity].
 */
class MushafPickerPanel(
    ctx: Context,
    private val onPage: (page: Int, surah: Int?) -> Unit,   // surah - выбор во вкладке «سورة»
    private val onReciter: (Quran.Reciter) -> Unit,
    private val onToggleMode: () -> Unit,
    private val onClose: () -> Unit,
) : FrameLayout(ctx) {
    var tab = Tab.SURAH
        private set
    private var screen = 0
    private var group: Int? = null          // вкладка «صفحة»: открытый диапазон
    private var page = 1
    private var surah: Int? = null
    private var reciter = Quran.Reciter.HUSARY
    private var repeatPage = false
    private var wide = true

    private val title = TextView(ctx).apply {
        setTextColor(GOLD)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        maxLines = 1
    }
    private val tabs = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val header = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private lateinit var close: Button
    private val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val up = navButton("▲", R.string.mf_pick_prev) { go(-1) }
    private val down = navButton("▼", R.string.mf_pick_next) { go(+1) }
    private val range = TextView(ctx).apply {
        setTextColor(MUTED)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        gravity = Gravity.CENTER
    }
    private val hint = TextView(ctx).apply {
        setTextColor(MUTED)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        gravity = Gravity.CENTER
        maxLines = 2
    }

    init {
        setBackgroundColor(PANEL_BG)
        isClickable = true                    // касания не проходят к странице под панелью
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        val close = Button(ctx).apply {
            text = ctx.getString(R.string.mf_close)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(TEXT)
            background = rounded(CELL_BG, STROKE)
            setOnClickListener { onClose() }
        }
        this.close = close
        val side = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(up, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(range, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(6) })
            addView(down, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(grid, LinearLayout.LayoutParams(0, -1, 1f))
            addView(side, LinearLayout.LayoutParams(dp(84), -1).apply { marginStart = dp(10) })
        }
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(6))
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
            addView(hint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        addView(column, LayoutParams(-1, -1))
    }

    /** Открыть на вкладке [tab]; экран - тот, где выбранное сейчас. */
    fun open(tab: Tab, page: Int, reciter: Quran.Reciter, repeatPage: Boolean, wide: Boolean, surah: Int? = this.surah) {
        this.surah = surah
        this.tab = tab
        this.page = page
        this.reciter = reciter
        this.repeatPage = repeatPage
        this.wide = wide
        group = null
        layoutHeader()
        screen = MushafPick.screenOfCurrent(items(), MushafPick.grid(tab, wide).perScreen)
        render()
    }

    private fun items() = MushafPick.items(tab, page, reciter, group, surah)

    /** Машина: заголовок, вкладки и «إغلاق» в один ряд. Телефон (узко): заголовок с «إغلاق», вкладки - ряд под ними. */
    private fun layoutHeader() {
        for (v in listOf(title, tabs, close)) (v.parent as? android.view.ViewGroup)?.removeView(v)
        header.removeAllViews()
        if (wide) {
            header.orientation = LinearLayout.HORIZONTAL
            header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            header.addView(tabs, LinearLayout.LayoutParams(-2, dp(52)).apply { marginStart = dp(8); marginEnd = dp(8) })
            header.addView(close, LinearLayout.LayoutParams(dp(110), dp(52)))
        } else {
            header.orientation = LinearLayout.VERTICAL
            header.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                addView(close, LinearLayout.LayoutParams(dp(110), dp(48)))
            }, LinearLayout.LayoutParams(-1, -2))
            header.addView(tabs, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        }
    }

    /** Окно сменило форму (телефон <-> машина) - та же вкладка, сетка под новую форму. */
    fun reshape(wide: Boolean) {
        if (this.wide == wide) return
        open(tab, page, reciter, repeatPage, wide)
    }

    fun setRepeat(repeatPage: Boolean) {
        this.repeatPage = repeatPage
        if (tab == Tab.RECITER) renderTabs()
    }

    private fun go(d: Int) {
        val g = MushafPick.grid(tab, wide)
        val n = MushafPick.screens(items().size, g.perScreen)
        val s = (screen + d).coerceIn(0, n - 1)
        if (s == screen) return
        screen = s
        render()
    }

    private fun render() {
        title.text = context.getString(if (tab == Tab.RECITER) R.string.mf_pick_reciter else R.string.mf_pick_place)
        hint.text = context.getString(if (tab == Tab.RECITER) R.string.mf_pick_hint_reciter else R.string.mf_pick_hint_place)
        renderTabs()
        val g = MushafPick.grid(tab, wide)
        val all = items()
        val n = MushafPick.screens(all.size, g.perScreen)
        screen = screen.coerceIn(0, n - 1)
        val shown = MushafPick.slice(all, screen, g.perScreen)
        val first = screen * g.perScreen + 1
        range.text = context.getString(R.string.mf_pick_range, MushafText.arabicDigits(first),
            MushafText.arabicDigits(first + shown.size - 1), MushafText.arabicDigits(all.size))
        up.isEnabled = screen > 0
        down.isEnabled = screen < n - 1
        up.alpha = if (up.isEnabled) 1f else 0.35f
        down.alpha = if (down.isEnabled) 1f else 0.35f
        grid.removeAllViews()
        for (r in 0 until g.rows) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until g.cols) {
                val item = shown.getOrNull(r * g.cols + c)
                val lp = LinearLayout.LayoutParams(0, -1, 1f).apply { if (c > 0) marginStart = dp(8) }
                row.addView(if (item == null) View(context) else cell(item), lp)
            }
            grid.addView(row, LinearLayout.LayoutParams(-1, 0, 1f).apply { if (r > 0) topMargin = dp(8) })
        }
    }

    private fun renderTabs() {
        tabs.removeAllViews()
        val choices: List<Pair<String, () -> Unit>> = if (tab == Tab.RECITER) listOf(
            context.getString(R.string.mf_mode_continuous) to { if (repeatPage) onToggleMode() },
            context.getString(R.string.mf_mode_repeat) to { if (!repeatPage) onToggleMode() },
        ) else listOf(
            context.getString(R.string.mf_tab_surah) to { open(Tab.SURAH, page, reciter, repeatPage, wide) },
            context.getString(R.string.mf_tab_juz) to { open(Tab.JUZ, page, reciter, repeatPage, wide) },
            context.getString(R.string.mf_tab_page) to { open(Tab.PAGE, page, reciter, repeatPage, wide) },
        )
        val selected = when (tab) {
            Tab.RECITER -> if (repeatPage) 1 else 0
            Tab.SURAH -> 0
            Tab.JUZ -> 1
            Tab.PAGE -> 2
        }
        tabs.background = rounded(CELL_BG, Color.TRANSPARENT)
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4))
        choices.forEachIndexed { i, (label, act) ->
            val on = i == selected
            tabs.addView(Button(context).apply {
                text = label
                isAllCaps = false
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(if (on) BG else TEXT)
                background = rounded(if (on) GOLD else Color.TRANSPARENT, Color.TRANSPARENT)
                minWidth = dp(if (tab == Tab.RECITER) 120 else 84)
                setPadding(dp(12), 0, dp(12), 0)
                isSelected = on
                setOnClickListener { act() }
            }, if (wide) LinearLayout.LayoutParams(-2, -1) else LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    /** Окно мусхафа шире высоты (панель до первого показа ещё не измерена - берём размер родителя). */
    private fun lowWindow(): Boolean {
        val host = (parent as? View)?.takeIf { it.width > 0 } ?: this
        return host.width > host.height && host.height > 0
    }

    private fun cell(item: MushafPick.Item): View {
        val num = MushafText.arabicDigits(item.num)
        val label = when (tab) {
            // HOG (ADR 0084): узкая сетка в низком окне (плашка рядом с картой) - номер и название в одну строку
            Tab.SURAH -> if (!wide && lowWindow()) "$num  ${item.label}" else "$num\n${item.label}"
            Tab.JUZ -> context.getString(R.string.mf_head_juz, num)
            Tab.PAGE -> if (item.group) "$num–${MushafText.arabicDigits(item.last)}" else num
            Tab.RECITER -> if (item.current) "✓ ${item.label}" else item.label
        }
        return Button(context).apply {
            text = label
            isAllCaps = false
            maxLines = 2
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (tab == Tab.PAGE && !item.group) 18f else 16f)
            setTextColor(if (item.current) BG else TEXT)
            background = rounded(if (item.current) GOLD else CELL_BG, if (item.current) Color.TRANSPARENT else STROKE)
            setPadding(dp(4), dp(2), dp(4), dp(2))
            minHeight = 0
            minimumHeight = 0
            isSelected = item.current
            setOnClickListener {
                when {
                    tab == Tab.RECITER -> onReciter(Quran.Reciter.values()[item.target])
                    item.group -> { group = item.target; screen = 0; render() }   // второе касание - страница
                    else -> onPage(item.target, if (tab == Tab.SURAH) item.num else null)
                }
            }
        }
    }

    private fun navButton(label: String, desc: Int, onClick: () -> Unit) = Button(context).apply {
        text = label
        contentDescription = context.getString(desc)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        setTextColor(TEXT)
        background = rounded(NAV_BG, Color.TRANSPARENT)
        setOnClickListener { onClick() }
    }

    private fun rounded(fill: Int, stroke: Int) = GradientDrawable().apply {
        cornerRadius = dp(12).toFloat()
        setColor(fill)
        if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        val BG = Color.rgb(0x14, 0x17, 0x1C)
        val PANEL_BG = Color.rgb(0x10, 0x13, 0x17)
        val CELL_BG = Color.rgb(0x1E, 0x23, 0x2B)
        val NAV_BG = Color.rgb(0x26, 0x2C, 0x35)
        val STROKE = Color.rgb(0x2E, 0x34, 0x3E)
        val GOLD = Color.rgb(0xC9, 0xA8, 0x5C)
        val TEXT = Color.rgb(0xE8, 0xE2, 0xD2)
        val MUTED = Color.rgb(0x9A, 0xA0, 0xA8)
    }
}
