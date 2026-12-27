package com.sarvammaya.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import java.util.UUID

private const val PATIENCE = 25_000L // writing takes a second or two; past this something went wrong

/** The newest receipt from the server. */
object Receipts {
    private var latest: JSONObject? = null
    var onArrive: (JSONObject) -> Unit = {}

    fun arrived(receipt: JSONObject) {
        latest = receipt
        onArrive(receipt)
    }

    fun find(call: String): JSONObject? = latest?.takeIf { it.getString("call") == call }
}

/** A dashed line across the paper. */
private class Dashes(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = LINE
        strokeWidth = context.dp(2).toFloat()
        pathEffect = DashPathEffect(floatArrayOf(context.dp(6).toFloat(), context.dp(5).toFloat()), 0f)
    }

    override fun onDraw(canvas: Canvas) = canvas.drawLine(0f, height / 2f, width.toFloat(), height / 2f, paint)
}

/** White paper with a torn top edge. */
private class Paper(context: Context) : LinearLayout(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE }
    private val edge = Path()

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        setPadding(context.dp(24), context.dp(30), context.dp(24), context.dp(20))
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        edge.reset()
        val teeth = 22
        val step = w / teeth.toFloat()
        val deep = context.dp(7).toFloat()
        edge.moveTo(0f, h.toFloat())
        edge.lineTo(0f, deep)
        repeat(teeth) {
            edge.lineTo(step * (it + 0.5f), 0f)
            edge.lineTo(step * (it + 1), deep)
        }
        edge.lineTo(w.toFloat(), h.toFloat())
        edge.close()
    }

    override fun onDraw(canvas: Canvas) = canvas.drawPath(edge, paint)
}

/** The red printer on the table. The paper comes up out of its slot. */
private class Printer(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var working = true
        set(on) { field = on; invalidate() }

    override fun onDraw(canvas: Canvas) {
        fun box(l: Float, t: Float, r: Float, b: Float, round: Int, color: Int) {
            paint.color = color
            canvas.drawRoundRect(l, t, r, b, context.dp(round).toFloat(), context.dp(round).toFloat(), paint)
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val d = context.dp(1).toFloat()
        canvas.drawColor(BLUE) // the same table as in the scene behind
        box(10 * d, 6 * d, w - 10 * d, h - 8 * d, 20, 0xFFE93A22.toInt())
        box(10 * d, 6 * d, w - 10 * d, 26 * d, 14, 0xFFFF7A5E.toInt())
        box(10 * d, h - 26 * d, w - 10 * d, h - 8 * d, 14, 0xFFBE2A15.toInt())
        box(22 * d, 0f, w - 22 * d, 12 * d, 6, 0xFF8E1D12.toInt()) // the slot
        paint.color = if (working) 0xFFFFD98A.toInt() else 0xFF7CE0A8.toInt()
        canvas.drawCircle(w - 38 * d, h / 2 + 6 * d, 6 * d, paint)
        paint.color = 0xFF8E1D12.toInt()
        repeat(3) { canvas.drawCircle((38 + it * 14) * d, h / 2 + 6 * d, 3.5f * d, paint) }
    }
}

/** After a call: a receipt prints itself with what it was about and what to do next. Nothing is kept until the owner says so. */
class ReceiptActivity : Activity() {
    private lateinit var number: String
    private lateinit var call: String
    private lateinit var paper: Paper
    private lateinit var scroll: ScrollView
    private lateinit var printer: Printer
    private lateinit var status: TextView
    private lateinit var keep: Button
    private lateinit var note: Button
    private val main = Handler(Looper.getMainLooper())
    private val waiting = ArrayDeque<View>()
    private var feeding = false
    private var shown = 0 // how much paper is out
    private var receipt: JSONObject? = null
    private var written = false
    private val todo = mutableListOf<Pair<CheckBox, String>>()

    private val giveUp = Runnable { if (!written) finishPrinting(null) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        number = intent.getStringExtra(NUMBER) ?: return finish()
        call = intent.getStringExtra(CALL).orEmpty()
        paper = Paper(this)
        // the paper sits at the bottom, so it grows upwards out of the slot
        val tray = FrameLayout(this).apply {
            setPadding(dp(34), dp(24), dp(34), 0)
            addView(paper, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM))
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(tray)
            setOnTouchListener { _, _ -> feeding } // paper being printed can't be pulled
        }
        printer = Printer(this)
        status = label("", 17f, WHITE, 600).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        keep = pill("Keep it", WHITE, BLUE, R.drawable.ic_check) { keep() }
        note = pill("Add a note", DEEP, WHITE, R.drawable.ic_mic) {
            if (receipt != null) save()
            startActivity(NoteActivity.afterCall(this, number, intent.getIntExtra(SECONDS, 0) / 60, intent.getLongExtra(ENDED, 0)))
            finish()
        }
        val table = column().apply {
            setBackgroundColor(BLUE)
            setPadding(dp(16), dp(4), dp(16), dp(18))
            addView(status)
            addView(row().apply {
                addView(note, box(0, weight = 1f))
                addView(keep, box(0, weight = 1f).apply { marginStart = dp(10) })
            }, box(top = 12))
            addView(pill("Throw it away", BLUE, WHITE) { finish() }, box(top = 2))
        }
        setContentView(column().apply {
            fitsSystemWindows = true
            setBackgroundColor(DAY_SKY)
            addView(FrameLayout(this@ReceiptActivity).apply {
                addView(Scene(this@ReceiptActivity, R.drawable.scene_voice, DAY_SKY), FrameLayout.LayoutParams(FILL, FILL))
                addView(scroll, FrameLayout.LayoutParams(FILL, FILL))
            }, box(height = 0, weight = 1f))
            addView(printer, box(height = dp(74)))
            addView(table)
        })
        bars(DAY_SKY, true, BLUE, false)
        keep.enable(false)
        status.text = "Printing…"

        header()
        if (call.isEmpty()) finishPrinting(null)
        else {
            status.text = "Maya is writing your receipt…"
            Receipts.find(call)?.let(::finishPrinting) ?: run {
                Receipts.onArrive = { if (it.getString("call") == call && !written) finishPrinting(it) }
                main.postDelayed(giveUp, PATIENCE)
            }
        }
    }

    override fun onDestroy() {
        Receipts.onArrive = {}
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ----- what is on it -----
    private fun text(content: CharSequence, size: Float, weight: Int = 500, color: Int = INK, wide: Boolean = false) = label(content, size, color, weight, wide)

    private fun line(name: String, value: String) = row(text(name, 15f, 400, GREY)).apply {
        addView(text(value, 15f, 600).apply { gravity = Gravity.END }, box(0, weight = 1f))
    }

    private fun header() {
        val ended = intent.getLongExtra(ENDED, 0)
        val seconds = intent.getIntExtra(SECONDS, 0)
        print(text("Sarvam Maya", 15f, 600, GREY).apply { gravity = Gravity.CENTER })
        print(text(People.nameOf(this, number), 30f, 700, wide = true).apply { gravity = Gravity.CENTER }, 2)
        print(Dashes(this), 10, dp(10))
        print(line("When", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ended - seconds * 1000L))), 10)
        print(line("Talked for", if (seconds < 60) "$seconds sec" else "${seconds / 60} min ${seconds % 60} sec"), 4)
        print(Dashes(this), 10, dp(10))
    }

    private fun finishPrinting(made: JSONObject?) {
        written = true
        main.removeCallbacks(giveUp)
        val summary = made?.optString("summary").orEmpty()
        val actions = made?.optJSONArray("actions")?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()
        val cards = made?.optJSONArray("cards")?.let(::readCards).orEmpty()
        val known = People.find(this, number)?.cards.orEmpty().map { it.id }.toSet()
        if (summary.isEmpty() && actions.isEmpty()) {
            print(text("What did you two talk about?", 22f, 700, wide = true), 14)
            print(text("Add a note and Maya will remember it for next time.", 16f, 400), 4)
        } else {
            receipt = made
            print(text(summary, 19f, 500), 14)
            val feeling = made!!.optString("feeling")
            if (feeling.isNotEmpty()) print(row(View(this).apply {
                background = rounded(FEELINGS[feeling] ?: LINE, dp(6).toFloat())
                layoutParams = box(dp(12), dp(12)).apply { marginEnd = dp(8) }
            }, text("Seemed $feeling", 16f, 600)), 10)
            if (actions.isNotEmpty()) {
                print(Dashes(this), 12, dp(10))
                print(text("To do", 22f, 700, wide = true), 10)
                val them = People.nameOf(this, number)
                actions.forEach {
                    val what = it.getString("what").replaceFirstChar(Char::uppercase)
                    if (it.getString("who") == "me") print(CheckBox(this).apply {
                        this.text = what
                        textSize = 18f
                        anek(500)
                        setTextColor(INK)
                        buttonTintList = android.content.res.ColorStateList.valueOf(BLUE)
                        minHeight = dp(44)
                        setPadding(dp(6), 0, 0, 0)
                        contentDescription = "$what. Tick it if it’s already done"
                        todo += this to what
                    }) else print(text("$them: ${what.replaceFirstChar(Char::lowercase)}", 17f, 400), 6)
                }
            }
            val fresh = cards.filter { it.id !in known }
            if (fresh.isNotEmpty()) {
                print(Dashes(this), 12, dp(10))
                print(text("Next time", 22f, 700, wide = true), 10)
                fresh.forEach { print(text(cardText(it), 17f, 400), 6) }
            }
            val said = made.optInt("said")
            if (said > 0) {
                print(Dashes(this), 14, dp(10))
                print(pill("Maya spoke $said ${if (said == 1) "time" else "times"} for you. Hear it", WHITE, BLUE) {
                    startActivity(FeedbackActivity.open(this, call))
                }.apply { textSize = 16f; setPadding(0, 0, 0, 0) }, 4)
            }
        }
        print(text("Thanks for calling.", 15f, 400, GREY).apply { gravity = Gravity.CENTER }, 14)
        waiting += View(this).apply { tag = DONE }
        feed()
    }

    // ----- printing -----
    private fun print(view: View, top: Int = 0, height: Int = WRAP) {
        view.layoutParams = box(height = height, top = top)
        waiting += view
        feed()
    }

    /** Feeds one line, in the small jerks of a real printer, then the next. */
    private fun feed() {
        if (feeding) return
        val next = waiting.removeFirstOrNull() ?: return
        if (next.tag == DONE) return done()
        feeding = true
        paper.addView(next)
        paper.measure(View.MeasureSpec.makeMeasureSpec(scroll.width.takeIf { it > 0 }?.minus(dp(68)) ?: (resources.displayMetrics.widthPixels - dp(68)), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val tall = paper.measuredHeight
        val from = shown
        paper.translationY = (tall - from).toFloat()
        scroll.post { scroll.scrollTo(0, tall) }
        paper.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        ValueAnimator.ofInt(from, tall).apply {
            duration = (90 + (tall - from) / resources.displayMetrics.density * 2.2f).toLong()
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                shown = it.animatedValue as Int
                paper.translationY = (tall - shown).toFloat()
            }
            start()
        }
        main.postDelayed({ feeding = false; feed() }, 150 + ((tall - from) / resources.displayMetrics.density * 2.4f).toLong())
    }

    private fun done() {
        printer.working = false
        keep.enable(receipt != null)
        status.text = if (receipt != null) "Tick what’s done. Keep the rest for next time." else "Nothing written this time."
        paper.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (paper.height > scroll.height) scroll.smoothScrollTo(0, 0) // so it reads from the top
    }

    // ----- keeping -----
    private fun keep() {
        save()
        paper.animate().translationY(-scroll.height.toFloat() - paper.height).setDuration(320).withEndAction { finish() }.start()
        keep.enable(false)
    }

    private fun save() {
        val made = receipt ?: return
        val today = LocalDate.now().toString()
        val before = People.find(this, number) ?: Friend(number, PhoneBook.nameOf(this, number) ?: People.shown(number))
        val jobs = todo.filter { !it.first.isChecked }.map { Card(UUID.randomUUID().toString(), "do", it.second, "", today) }
        val memory = Memory(made.optString("date").ifEmpty { today }, made.optString("summary"), made.optString("feeling"))
        People.save(this, before.copy(
            cards = (before.cards.filter { it.kind == "do" } + jobs + readCards(made.getJSONArray("cards"))).distinctBy { it.id }.takeLast(MAX_CARDS + jobs.size),
            memories = (before.memories + listOf(memory).filter { it.summary.isNotEmpty() }).takeLast(MAX_MEMORIES),
            lastCall = maxOf(before.lastCall, intent.getLongExtra(ENDED, 0)), muted = false,
        ))
        receipt = null // once is enough
    }

    companion object {
        private const val NUMBER = "number"
        private const val SECONDS = "seconds"
        private const val ENDED = "ended"
        private const val CALL = "call"
        private const val DONE = "done"

        /** [call] is empty when Maya wasn't on the call. */
        fun print(context: Context, number: String, seconds: Int, endedAt: Long, call: String) = Intent(context, ReceiptActivity::class.java)
            .putExtra(NUMBER, number).putExtra(SECONDS, seconds).putExtra(ENDED, endedAt).putExtra(CALL, call).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
