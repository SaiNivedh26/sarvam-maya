package com.sarvammaya.app

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Colours, type and controls shared by the screens. */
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

fun Context.label(content: CharSequence, size: Float, color: Int, weight: Int = 500, wide: Boolean = false) =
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

/** A small button in its own colour, for the end of a row. */
fun Context.chip(label: String, color: Int, onClick: () -> Unit) = pill(label, color, WHITE, radius = 20, onClick = onClick).apply {
    textSize = 15f
    minHeight = dp(40)
    minimumHeight = dp(40)
    setPadding(dp(16), 0, dp(16), 0)
}

/** A heading. What there is to know about it stays behind the i, for whoever wants it. */
fun Activity.headed(title: String, more: String) = row().apply {
    addView(label(title, 24f, INK, 700, wide = true), box(0, weight = 1f))
    addView(iconButton(R.drawable.ic_info, GREY, "About ${title.lowercase()}") {
        AlertDialog.Builder(this@headed).setTitle(title).setMessage(more).setPositiveButton("OK", null).show()
    }, box(dp(48), dp(48)))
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

fun kindName(kind: String) = when (kind) {
    "ask" -> "Ask"
    "do" -> "Do"
    else -> "Tell"
}

/** "Ask", "Tell" or "Do" in bold blue, then what it is. */
fun cardText(card: Card) = SpannableString("${kindName(card.kind)}   ${card.line}").apply {
    val end = indexOf(' ')
    setSpan(ForegroundColorSpan(BLUE), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    setSpan(StyleSpan(Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

/** A drop-down list in the same box as the text fields. */
fun Context.picker(options: List<String>) = Spinner(this).apply {
    id = View.generateViewId()
    adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_dropdown_item, options) {
        override fun getView(position: Int, old: View?, parent: ViewGroup) = super.getView(position, old, parent).styled()
        override fun getDropDownView(position: Int, old: View?, parent: ViewGroup) =
            super.getDropDownView(position, old, parent).styled()

        private fun View.styled() = apply {
            (this as TextView).anek(400)
            textSize = 17f
            setTextColor(INK)
        }
    }
    // our own outline replaces the default background, so draw its arrow too
    background = LayerDrawable(arrayOf(fieldBox(), icon(R.drawable.ic_down, INK))).apply {
        setLayerSize(1, dp(20), dp(20))
        setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
        setLayerInsetEnd(1, dp(14))
    }
}

/** A bare icon that can be tapped. [name] is read aloud. */
fun Context.iconButton(id: Int, color: Int, name: String, onClick: () -> Unit) = ImageButton(this).apply {
    setImageDrawable(icon(id, color))
    contentDescription = name
    background = RippleDrawable(ColorStateList.valueOf(LINE and 0x55FFFFFF), null, null)
    setOnClickListener { onClick() }
}

/** A drawing with a back arrow and a title on its sky. */
fun Activity.titled(drawing: Int, sky: Int, title: TextView) = FrameLayout(this).apply {
    addView(Scene(this@titled, drawing, sky), FrameLayout.LayoutParams(FILL, WRAP))
    addView(row().apply {
        setPadding(dp(8), dp(10), dp(20), 0)
        addView(iconButton(R.drawable.ic_back, DUSK, "Back") { finish() }, box(dp(48), dp(48)))
        addView(title, box(0, weight = 1f))
    }, FrameLayout.LayoutParams(FILL, WRAP))
}

/** A text field in a box. */
fun Context.input(example: String, value: String, type: Int) = EditText(this).apply {
    id = View.generateViewId()
    isSaveEnabled = false // values come from the saved settings
    inputType = type
    hint = example
    textSize = 17f
    setTextColor(INK)
    setHintTextColor(GREY)
    anek(400) // after inputType, which can swap the typeface
    minHeight = dp(54)
    setPadding(dp(16), dp(12), dp(16), dp(12))
    background = fieldBox()
    setText(value)
}

fun View.show(on: Boolean) {
    visibility = if (on) View.VISIBLE else View.GONE
}

/** A text field with its label above it, added to this column. */
fun LinearLayout.field(name: String, example: String, value: String, type: Int): EditText {
    val input = context.input(example, value, type)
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

/** A page that opens over this one, in this app's own window stack, so Maya can come back to the front by herself. */
fun Activity.openPage(url: String) = url.startsWith("https://") && runCatching {
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).putExtras(Bundle().apply {
        putBinder("android.support.customtabs.extra.SESSION", null as IBinder?)
        putInt("android.support.customtabs.extra.TOOLBAR_COLOR", DAY_SKY)
    }))
}.isSuccess

/** A drawing as wide as the screen. Spare height above it is filled with the colour of its sky. */
open class Scene(context: Context, drawing: Int, private val sky: Int) : View(context) {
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

/** The incoming call: the receiver jumps in the rhythm of an old bell, twice and then a rest. The phone itself makes the sound. */
class RingingScene(context: Context) : Scene(context, R.drawable.scene_ringing, NIGHT_SKY) {
    private val receiver = context.getDrawable(R.drawable.receiver_ringing)!!
    private val waves = context.getDrawable(R.drawable.ring_waves)!!
    private val bell = ValueAnimator.ofFloat(0f, 3f).apply {
        duration = 3000
        repeatCount = ValueAnimator.INFINITE
        interpolator = null
        addUpdateListener { invalidate() }
    }

    override fun onVisibilityAggregated(seen: Boolean) {
        super.onVisibilityAggregated(seen)
        if (seen) bell.start() else bell.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = bell.animatedValue as? Float ?: 0f
        val ringing = now < 0.6f || now in 0.85f..1.45f
        val u = width / 390f
        val top = height - 648 * u
        val swing = if (ringing) sin(now * 2 * PI.toFloat() * 12) else 0f
        canvas.save()
        canvas.translate(0f, top - if (ringing) (5 + 4 * abs(swing)) * u else 0f)
        canvas.rotate(swing * 2.4f, 195 * u, 444 * u)
        receiver.setBounds(0, 0, width, (648 * u).toInt())
        receiver.draw(canvas)
        canvas.restore()
        waves.alpha = if (ringing) 255 else 70
        waves.setBounds(0, top.toInt(), width, height)
        waves.draw(canvas)
    }
}
