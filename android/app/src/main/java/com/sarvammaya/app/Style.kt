package com.sarvammaya.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ImageSpan
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Colours, type and controls shared by both screens. */
const val INK = 0xFF13141C.toInt()
const val BLUE = 0xFF2433E0.toInt()
const val PALE = 0xFFDDE5FF.toInt()
const val GROUND = 0xFFF2F2EF.toInt() // behind the settings groups
const val RULE = 0xFFE4E4E0.toInt()
const val GREY = 0xFF5B5E6E.toInt()
const val DIM = 0xFF30323F.toInt() // round controls on the dark screen
const val BUBBLE = 0xFF282A36.toInt()
const val LINE = 0xFF858899.toInt()
const val RED = 0xFFE93A22.toInt()
const val GREEN = 0xFF17935A.toInt()
const val WHITE = 0xFFFFFFFF.toInt()

const val FILL = LinearLayout.LayoutParams.MATCH_PARENT
const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

/** A weight of 1 along a zero-sized axis shares out the free space. */
fun Context.box(width: Int = FILL, height: Int = WRAP, weight: Float = 0f, top: Int = 0) =
    LinearLayout.LayoutParams(width, height, weight).apply { topMargin = dp(top) }

fun rounded(color: Int, vararg radii: Float) = GradientDrawable().apply {
    setColor(color)
    if (radii.size == 1) cornerRadius = radii[0]
    else cornerRadii = radii.flatMap { listOf(it, it) }.toFloatArray()
}

fun Context.icon(id: Int, color: Int, size: Int = 24): Drawable = getDrawable(id)!!.mutate().apply {
    setTint(color)
    setBounds(0, 0, dp(size), dp(size))
}

fun TextView.anek(weight: Int, wide: Boolean = false) {
    typeface = resources.getFont(R.font.anek_latin)
    fontVariationSettings = "'wght' $weight, 'wdth' ${if (wide) 125 else 100}"
}

fun Context.label(content: String, size: Float, color: Int, weight: Int = 500, wide: Boolean = false) =
    TextView(this).apply {
        text = content
        textSize = size
        setTextColor(color)
        anek(weight, wide)
    }

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

fun Context.row(vararg views: View) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    views.forEach(::addView)
}

private fun Context.plainButton(label: String, onClick: () -> Unit) = Button(this).apply {
    text = label
    isAllCaps = false
    stateListAnimator = null // no raised shadow
    minWidth = 0
    minimumWidth = 0
    setOnClickListener { onClick() }
}

/** A wide button, with an optional icon beside its label. */
fun Context.pill(
    label: String, background: Int, color: Int, icon: Int = 0,
    radius: Int = 28, onClick: () -> Unit,
) = plainButton(label, onClick).apply {
    textSize = 17f
    anek(600)
    setTextColor(color)
    minHeight = dp(56)
    setPadding(dp(18), dp(8), dp(18), dp(8))
    val shape = rounded(background, dp(radius).toFloat())
    this.background = RippleDrawable(ColorStateList.valueOf(color and 0x33FFFFFF), shape, null)
    if (icon != 0) {
        contentDescription = label
        text = SpannableString("i   $label").apply {
            setSpan(ImageSpan(icon(icon, color, 22), ImageSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}

/** A round call control with its label underneath. Colour it with [paint]. */
fun Context.round(label: String, size: Float = 14f, onClick: () -> Unit) = plainButton(label, onClick).apply {
    textSize = size
    anek(500)
    gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
    compoundDrawablePadding = dp(8)
    setPadding(0, 0, 0, 0)
    background = RippleDrawable(ColorStateList.valueOf(LINE and 0x55FFFFFF), null, null)
}

fun Button.paint(icon: Int, circle: Int, color: Int, text: Int, diameter: Int = 64) {
    setTextColor(text)
    // redrawing an unchanged control would be wasted work on every transcript line
    val look = listOf(icon, circle, color)
    if (tag == look) return
    tag = look
    val oval = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(circle)
    }
    val size = context.dp(diameter)
    val art = LayerDrawable(arrayOf(oval, context.icon(icon, color))).apply {
        val inner = size * 42 / 100
        setLayerSize(1, inner, inner)
        setLayerGravity(1, Gravity.CENTER)
        setBounds(0, 0, size, size)
    }
    setCompoundDrawables(null, art, null, null)
}

fun View.enable(on: Boolean) {
    isEnabled = on
    alpha = if (on) 1f else 0.4f
}

fun Context.fieldBox() = rounded(WHITE, dp(14).toFloat()).apply { setStroke(dp(1), LINE) }

/** A white block of settings rows. */
fun Context.group(vararg rows: View) = column().apply {
    background = rounded(WHITE, dp(16).toFloat())
    clipToOutline = true // keeps a pressed row inside the rounded corners
    rows.forEach { addView(it, it.layoutParams ?: box()) }
}

/** The thin line between two rows. */
fun Context.rule() = View(this).apply {
    background = InsetDrawable(ColorDrawable(RULE), dp(18), 0, dp(18), 0)
    minimumHeight = max(1, dp(1))
    layoutParams = box(height = max(1, dp(1)))
}

fun Context.settingsAction(label: String, color: Int = BLUE, weight: Int = 600, onClick: () -> Unit) =
    plainButton(label, onClick).apply {
        textSize = 18f
        anek(weight)
        setTextColor(color)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        minHeight = dp(60)
        setPadding(dp(18), dp(8), dp(18), dp(8))
        background = RippleDrawable(ColorStateList.valueOf(LINE and 0x33FFFFFF), null, ColorDrawable(WHITE))
    }

/** A row that opens something else. */
fun Context.settingsRow(label: String, onClick: () -> Unit) = settingsAction(label, INK, 400, onClick).apply {
    setCompoundDrawables(null, null, icon(R.drawable.ic_next, GREY, 20), null)
}

/** A text field under its label, followed by a line, added to this group. */
fun LinearLayout.field(name: String, example: String, value: String, type: Int): EditText {
    val side = context.dp(18)
    val input = EditText(context).apply {
        id = View.generateViewId()
        isSaveEnabled = false // values come from the saved settings
        inputType = type
        hint = example
        textSize = 18f
        setTextColor(INK)
        setHintTextColor(GREY)
        anek(400) // after inputType, which can swap the typeface
        background = null
        minHeight = context.dp(48)
        gravity = Gravity.TOP
        setPadding(side, context.dp(4), side, context.dp(12))
        setText(value)
    }
    addView(context.label(name, 15f, GREY, 400).apply {
        labelFor = input.id
        setPadding(side, context.dp(12), side, 0)
        setOnClickListener { input.requestFocus() }
    }, context.box())
    addView(input, context.box())
    addView(context.rule())
    return input
}

/** Colours the system bars to match the screen. [light] means dark icons. */
fun Activity.bars(top: Int, topLight: Boolean, bottom: Int = top, bottomLight: Boolean = topLight) {
    window.statusBarColor = top
    window.navigationBarColor = bottom
    val status = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
    val navigation = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    window.insetsController?.setSystemBarsAppearance(
        (if (topLight) status else 0) or (if (bottomLight) navigation else 0), status or navigation,
    )
}

/** Rounded voice bars. The shape is fixed: decoration, not a live sound level. */
class Wave(context: Context, color: Int, barDp: Int, gapDp: Int, private val seed: Double) : View(context) {
    private val bar = context.dp(barDp).toFloat()
    private val step = bar + context.dp(gapDp)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val count = (width / step).toInt() + 1
        val left = (width - count * step + step - bar) / 2
        for (i in 0 until count) {
            val swing = abs(sin(i * .55 * seed + .4) * cos(i * .23 + seed)) * .75 + abs(sin(i * 1.7 + seed)) * .25
            val fade = .35 + .65 * sin(PI * i / max(count - 1, 1))
            val tall = max(bar, (height * swing * fade).toFloat())
            val x = left + i * step
            canvas.drawRoundRect(x, (height - tall) / 2, x + bar, (height + tall) / 2, bar / 2, bar / 2, paint)
        }
    }
}
