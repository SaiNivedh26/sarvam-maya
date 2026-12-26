package com.sarvammaya.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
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
const val CREAM = 0xFFFFF4DC.toInt()
const val DEEP = 0xFF1822A8.toInt() // round controls on the table
const val EDGE = 0xFF6E79FF.toInt() // lit edge of the blue table
const val DUSK = 0xFF3A1030.toInt() // text on a daytime sky
const val EVENING_SKY = 0xFFFF9466.toInt()
const val DAY_SKY = 0xFF9CCBFF.toInt()
const val NIGHT_SKY = 0xFF35206B.toInt()
const val GREY = 0xFF5B5E6E.toInt()
const val DIM = 0xFF30323F.toInt() // round controls on the dark screen
const val LAND = 0xFF34123F.toInt() // the ground at night
const val BUBBLE = 0xFF5A2A66.toInt()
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
    radius: Int = 12, onClick: () -> Unit,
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

/** A blue button on the table, with its icon above the label. */
fun Context.tile(label: String, icon: Int, onClick: () -> Unit) = pill("", BLUE, WHITE, radius = 0, onClick = onClick).apply {
    textSize = 20f
    gravity = Gravity.START or Gravity.TOP
    setPadding(dp(20), dp(14), dp(12), dp(20))
    contentDescription = label
    text = SpannableString("i\n$label").apply {
        setSpan(ImageSpan(icon(icon, WHITE, 28), ImageSpan.ALIGN_BOTTOM), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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

/** A text field in a box with its label above it, added to this column. */
fun LinearLayout.field(name: String, example: String, value: String, type: Int): EditText {
    val input = EditText(context).apply {
        id = View.generateViewId()
        isSaveEnabled = false // values come from the saved settings
        inputType = type
        hint = example
        textSize = 17f
        setTextColor(INK)
        setHintTextColor(GREY)
        anek(400) // after inputType, which can swap the typeface
        minHeight = context.dp(54)
        setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
        background = context.fieldBox()
        setText(value)
    }
    addView(context.label(name, 15f, INK, 600).apply { labelFor = input.id }, context.box(top = 18))
    addView(input, context.box(top = 7))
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

/** A drawing as wide as the screen. Spare height above it is filled with the colour of its sky. */
class Scene(context: Context, drawing: Int, private val sky: Int) : View(context) {
    private val art = context.getDrawable(drawing)!!

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun tall(width: Int) = width * art.intrinsicHeight / art.intrinsicWidth

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        setMeasuredDimension(width, resolveSize(tall(width), heightSpec))
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(sky)
        art.setBounds(0, height - tall(width), width, height)
        art.draw(canvas)
    }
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
