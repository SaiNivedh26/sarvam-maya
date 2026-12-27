package com.sarvammaya.app

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.cos
import kotlin.math.sin

private const val PLATE = 0xFFFFF1C9.toInt()
private const val WHEEL = 0xFFF3D79C.toInt()
private const val WINE = 0xFF5B1F4E.toInt()
private const val DAY = 86_400_000L

/** Where each number sits on a real dial: 1 at the top right, then round to 0 at the lower right. */
private fun angle(digit: Int) = if (digit == 0) 30f else -30f - 30f * digit

/** The red phone from the drawing, close up, with a dial that works. Numbers stay put and the wheel turns. */
class DialPhone(context: Context, private val dialled: (Char) -> Unit, private val call: () -> Unit) : FrameLayout(context) {
    private val art = context.getDrawable(R.drawable.scene_dial)!!
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val print = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = resources.getFont(R.font.anek_latin)
        fontVariationSettings = "'wght' 700, 'wdth' 100"
        textAlign = Paint.Align.CENTER
        color = WINE
    }
    private val wheel = Path()
    private var turn = 0f
    private var turning: AnimatorSet? = null
    private val keys = List(10) { key(it) }
    private val centre = Button(context).apply {
        background = null
        setOnClickListener { call() }
    }
    var ready = false
        set(on) {
            field = on
            centre.contentDescription = if (on) "Call" else "Last number"
            invalidate()
        }

    init {
        setWillNotDraw(false)
        keys.forEach(::addView)
        addView(centre)
        ready = false
    }

    private fun key(digit: Int) = Button(context).apply {
        background = null
        contentDescription = "$digit"
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            spin(digit)
            dialled('0' + digit)
        }
        if (digit == 0) setOnLongClickListener {
            spin(0)
            dialled('+')
            true
        }
    }

    /** To the finger stop and back. The number is taken at once, so nobody waits for the wheel. */
    private fun spin(digit: Int) {
        turning?.cancel()
        val far = 8f - angle(digit)
        fun part(from: Float, to: Float, ms: Float) = ValueAnimator.ofFloat(from, to).apply {
            duration = ms.toLong()
            addUpdateListener { turn = it.animatedValue as Float; invalidate() }
        }
        turning = AnimatorSet().apply {
            playSequentially(
                part(0f, far, 90 + far * 0.7f).apply { interpolator = AccelerateDecelerateInterpolator() },
                part(far, 0f, 120 + far * 1.3f).apply { interpolator = LinearInterpolator() }, // the governor holds it steady
            )
            start()
        }
    }

    private val unit get() = width / 390f

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val wide = MeasureSpec.getSize(widthSpec)
        val u = wide / 390f
        fun exactly(size: Float) = MeasureSpec.makeMeasureSpec(size.toInt(), MeasureSpec.EXACTLY)
        keys.forEach { it.measure(exactly(HOLE * 2 * u), exactly(HOLE * 2 * u)) }
        centre.measure(exactly(CAP * 2 * u), exactly(CAP * 2 * u))
        setMeasuredDimension(wide, (606 * u).toInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val u = unit
        fun put(v: View, x: Float, y: Float) {
            val half = v.measuredWidth / 2
            v.layout((x * u).toInt() - half, (y * u).toInt() - half, (x * u).toInt() + half, (y * u).toInt() + half)
        }
        keys.forEachIndexed { digit, key ->
            val at = Math.toRadians(angle(digit).toDouble())
            put(key, X + RING * cos(at).toFloat(), Y + RING * sin(at).toFloat())
        }
        put(centre, X, Y)
        art.setBounds(0, 0, width, height)
        wheel.reset()
        wheel.fillType = Path.FillType.EVEN_ODD
        wheel.addCircle(X, Y, 132f, Path.Direction.CW)
        repeat(10) {
            val at = Math.toRadians(angle(it).toDouble())
            wheel.addCircle(X + RING * cos(at).toFloat(), Y + RING * sin(at).toFloat(), HOLE - 1f, Path.Direction.CW)
        }
    }

    override fun onDraw(canvas: Canvas) {
        art.draw(canvas)
        canvas.scale(unit, unit)
        paint.color = 0xFF8E1D12.toInt()
        canvas.drawCircle(X, Y + 3, 143f, paint)
        paint.color = PLATE
        canvas.drawCircle(X, Y, 139f, paint)
        print.textSize = 27f
        repeat(10) {
            val at = Math.toRadians(angle(it).toDouble())
            val x = X + RING * cos(at).toFloat()
            val y = Y + RING * sin(at).toFloat()
            canvas.drawText("$it", x, y + 9f, print)
        }
        canvas.save()
        canvas.rotate(turn, X, Y)
        paint.color = WHEEL
        canvas.drawPath(wheel, paint)
        canvas.restore()
        // the finger stop
        paint.color = 0xFF8E1D12.toInt()
        canvas.save()
        canvas.rotate(2f, X, Y)
        canvas.drawRoundRect(X + 78, Y - 5, X + 143, Y + 5, 5f, 5f, paint)
        canvas.restore()
        paint.color = if (ready) GREEN else RED
        canvas.drawCircle(X, Y, CAP, paint)
        context.icon(if (ready) R.drawable.ic_call else R.drawable.ic_history, WHITE).apply {
            setBounds((X - 19).toInt(), (Y - 19).toInt(), (X + 19).toInt(), (Y + 19).toInt())
            draw(canvas)
        }
    }

    companion object {
        private const val X = 195f
        private const val Y = 420f
        private const val RING = 101f
        private const val HOLE = 25f
        private const val CAP = 46f
    }
}

/** What the phone’s own history, without Maya’s calls, says about the last seven days. */
class Week(calls: List<PastCall>, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) {
    private val today = day(now, zone)
    private val talked = calls.filter { it.seconds > 0 && personKey(it.number) != null }
    private val recent = talked.filter { day(it.at, zone) > today.minusDays(7) }

    /** Minutes for each day, oldest first, today last. */
    val minutes: List<Int> = (6L downTo 0).map { back -> recent.filter { day(it.at, zone) == today.minusDays(back) }.sumOf { it.seconds }.toInt() / 60 }
    val names: List<String> = (6L downTo 0).map { today.minusDays(it).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).take(2) }
    val total = (recent.sumOf { it.seconds } / 60).toInt()
    val people = recent.distinctBy { personKey(it.number) }.size

    /** People the owner used to talk to and hasn't lately, the ones they talked to most first. */
    val quiet: List<PastCall> = talked.groupBy { personKey(it.number) }.values
        .filter { it.size >= 2 && it.sumOf(PastCall::seconds) >= 180 && now - it.maxOf(PastCall::at) > 5 * DAY }
        .sortedByDescending { it.sumOf(PastCall::seconds) }.take(3).map { calls -> calls.maxBy(PastCall::at) }

    private fun day(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
}

/** Minutes talked on each of the last seven days. */
class WeekBars(context: Context, private val week: Week) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val print = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = resources.getFont(R.font.anek_latin)
        textAlign = Paint.Align.CENTER
    }

    init {
        contentDescription = week.names.zip(week.minutes).joinToString { (day, minutes) -> "$day $minutes minutes" }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) = setMeasuredDimension(MeasureSpec.getSize(widthSpec), context.dp(132))

    override fun onDraw(canvas: Canvas) {
        val slot = width / 7f
        val floor = height - context.dp(26).toFloat()
        val most = maxOf(week.minutes.max(), 1)
        week.minutes.forEachIndexed { i, minutes ->
            val x = slot * i + slot / 2
            val half = slot * 0.33f
            val tall = if (minutes == 0) context.dp(4).toFloat() else maxOf(context.dp(10).toFloat(), (floor - context.dp(24)) * minutes / most)
            paint.color = if (minutes == 0) 0xFFE9DDBF.toInt() else if (i == 6) RED else BLUE
            canvas.drawRoundRect(x - half, floor - tall, x + half, floor, context.dp(6).toFloat(), context.dp(6).toFloat(), paint)
            print.fontVariationSettings = "'wght' ${if (i == 6) 700 else 500}, 'wdth' 100"
            print.textSize = context.dp(14).toFloat()
            print.color = INK
            canvas.drawText(week.names[i], x, height - context.dp(6).toFloat(), print)
            if (minutes > 0) canvas.drawText("$minutes", x, floor - tall - context.dp(6), print)
        }
    }
}

/** The first screen: a phone to dial with, who has gone quiet, and the way to everything else. */
class Home(private val activity: Activity, topRow: (View, Int) -> View, makeDefault: () -> Unit) {
    private val title = activity.label("Sarvam\nMaya", 42f, DUSK, 700, wide = true).apply { setLineSpacing(0f, 0.85f) }
    private val number = activity.label("", 44f, DUSK, 700, wide = true).apply {
        maxLines = 1
        gravity = Gravity.CENTER_VERTICAL
        setAutoSizeTextTypeUniformWithConfiguration(20, 44, 2, android.util.TypedValue.COMPLEX_UNIT_SP)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val hint = activity.label("", 17f, DUSK, 600).apply { maxLines = 2; maxWidth = activity.dp(230); minHeight = activity.dp(44); gravity = Gravity.CENTER_VERTICAL }
    private val erase = activity.iconButton(R.drawable.ic_erase, DUSK, "Delete the last digit") { type(typed.dropLast(1)) }.apply {
        setOnLongClickListener { type(""); true }
    }
    private val typing = activity.row(number.apply { layoutParams = activity.box(0, FILL, 1f) }, erase.apply { layoutParams = activity.box(activity.dp(52), activity.dp(52)) })
    private val dial = DialPhone(activity, { type((typed + it).take(16)) }, ::callOrRecall)
    private val roleRow = activity.column()
    private val updateRow = activity.column()
    private val week = activity.column()
    private var typed = ""
    private var contacts = emptyList<PhoneContact>()
    private var history = emptyList<PastCall>()
    private var match: PhoneContact? = null
    private var nudge: PastCall? = null
    val view: View

    init {
        val header = FrameLayout(activity).apply {
            addView(dial, FrameLayout.LayoutParams(FILL, WRAP))
            addView(activity.column().apply {
                setPadding(activity.dp(22), activity.dp(14), activity.dp(14), 0)
                addView(topRow(activity.label("", 16f, DUSK), DUSK))
                addView(title, activity.box(top = 4))
                addView(typing, activity.box(height = activity.dp(68), top = 12))
                addView(hint)
            }, FrameLayout.LayoutParams(FILL, WRAP))
        }
        fun edge() = View(activity).apply { setBackgroundColor(EDGE) }
        fun pair(left: Button, right: Button) = activity.row().apply {
            isBaselineAligned = false
            gravity = Gravity.TOP
            addView(left, activity.box(0, weight = 1f))
            addView(edge(), activity.box(activity.dp(1), FILL))
            addView(right, activity.box(0, weight = 1f))
        }
        fun go(name: String, icon: Int, to: Class<*>) = activity.tile(name, icon) { activity.startActivity(Intent(activity, to)) }
        roleRow.addView(activity.tile("Make Maya my phone app", R.drawable.ic_call, makeDefault))
        roleRow.addView(edge(), activity.box(height = activity.dp(1)))
        val table = activity.column().apply {
            setBackgroundColor(BLUE)
            addView(updateRow)
            addView(roleRow)
            addView(pair(go("People", R.drawable.ic_people, PeopleActivity::class.java), go("Recent calls", R.drawable.ic_history, PhoneActivity::class.java)))
            addView(edge(), activity.box(height = activity.dp(1)))
            addView(pair(go("My voice", R.drawable.ic_mic, VoiceActivity::class.java), go("Feedback loop", R.drawable.ic_loop, FeedbackActivity::class.java)))
        }
        week.setPadding(activity.dp(22), activity.dp(28), activity.dp(22), activity.dp(34))
        view = ScrollView(activity).apply {
            setBackgroundColor(CREAM)
            addView(activity.column().apply {
                addView(header)
                addView(table)
                addView(week)
            })
        }
        type("")
    }

    fun type(value: String) {
        typed = value
        val digits = typed.filter { it.isDigit() }
        match = if (digits.length < 3) null else contacts.firstOrNull { it.number.filter(Char::isDigit).let { n -> n.endsWith(digits) || n.takeLast(10).startsWith(digits) } }
        title.show(typed.isEmpty())
        typing.show(typed.isNotEmpty())
        number.text = if (typed.length > 4) People.shown(typed) else typed
        dial.ready = typed.isNotEmpty()
        val quiet = nudge
        hint.text = when {
            typed.isNotEmpty() -> match?.let { if (personKey(typed) == personKey(it.number)) it.name else "${it.name}?  Tap to use" }.orEmpty()
            quiet != null -> "${name(quiet)} hasn’t heard from you in ${(System.currentTimeMillis() - quiet.at) / DAY} days"
            else -> ""
        }
        hint.setOnClickListener { (match?.number ?: nudge?.number?.takeIf { typed.isEmpty() })?.let { type(it.filter { c -> c.isDigit() || c == '+' }) } }
        hint.isClickable = hint.text.isNotEmpty()
    }

    private fun name(c: PastCall) = People.nameOf(activity, c.number)

    /** Calls what was dialled. With nothing dialled, brings back the last number, to check before calling. */
    private fun callOrRecall() {
        if (typed.isNotEmpty()) return activity.call(typed)
        history.firstOrNull { it.number.isNotEmpty() && !Calls.isMaya(it.number) }?.let { type(it.number) }
    }

    fun refresh(isDefault: Boolean) {
        roleRow.show(!isDefault)
        thread {
            val calls = PhoneBook.calls(activity).filter { !Calls.isMaya(it.number) }
            val people = PhoneBook.contacts(activity)
            val seen = Week(calls)
            activity.runOnUiThread {
                history = calls
                contacts = people
                nudge = seen.quiet.firstOrNull()
                type(typed)
                showWeek(seen)
            }
        }
        Update.check(activity) { update ->
            updateRow.removeAllViews()
            if (update == null) return@check
            updateRow.addView(activity.tile("Update Maya", R.drawable.ic_update) { Update.offer(activity, update) }.apply { setBackgroundColor(DEEP) })
            Update.offerOnce(activity, update)
        }
    }

    private fun showWeek(seen: Week) {
        week.removeAllViews()
        if (!PhoneBook.allowed(activity, Manifest.permission.READ_CALL_LOG)) {
            week.addView(activity.label("Your week on the phone", 24f, INK, 700, wide = true))
            week.addView(activity.label("See how much you talked, and who you haven’t called in a while. It’s worked out on this phone and never sent anywhere.", 16f, INK, 400), activity.box(top = 6))
            week.addView(activity.pill("Allow call history", BLUE, WHITE) { activity.requestPermissions(PhoneBook.PERMISSIONS, 3) }, activity.box(top = 14))
            return
        }
        val said = if (seen.total == 0) "A quiet week so far" else
            "${seen.total} minutes with ${seen.people} ${if (seen.people == 1) "person" else "people"}"
        week.addView(activity.label(said, 24f, INK, 700, wide = true))
        week.addView(activity.label("Your last seven days, in minutes", 16f, GREY, 400), activity.box(top = 2))
        week.addView(WeekBars(activity, seen), activity.box(top = 14))
        if (seen.quiet.isEmpty()) return
        week.addView(activity.label("It’s been a while", 24f, INK, 700, wide = true), activity.box(top = 30))
        seen.quiet.forEach { c ->
            week.addView(activity.row().apply {
                background = rounded(WHITE, activity.dp(16).toFloat())
                setPadding(activity.dp(18), activity.dp(10), activity.dp(6), activity.dp(10))
                addView(activity.column().apply {
                    addView(activity.label(name(c), 19f, INK, 700))
                    addView(activity.label(lastCallText(c.at, System.currentTimeMillis()).replaceFirstChar(Char::uppercase), 15f, GREY, 400), activity.box(top = 2))
                }, activity.box(0, weight = 1f))
                addView(activity.iconButton(R.drawable.ic_call, GREEN, "Call ${name(c)}") { activity.call(c.number) }, activity.box(activity.dp(48), activity.dp(48)))
            }, activity.box(top = 10))
        }
    }
}
