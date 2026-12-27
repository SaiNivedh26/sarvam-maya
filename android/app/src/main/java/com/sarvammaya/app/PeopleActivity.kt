package com.sarvammaya.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.concurrent.thread

/** Everyone the owner keeps notes for, or one of them when opened with a number. */
class PeopleActivity : Activity() {
    private lateinit var title: TextView
    private lateinit var content: LinearLayout
    private val number: String? by lazy { intent.getStringExtra(NUMBER) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title = label("People", 28f, DUSK, 700, wide = true).apply { maxLines = 1 }
        content = column().apply { setPadding(dp(20), dp(20), dp(20), dp(30)) }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_home, EVENING_SKY, title))
                addView(content)
            })
        })
        bars(EVENING_SKY, true, CREAM, true)
    }

    override fun onResume() {
        super.onResume()
        render() // notes may have changed on the screen we came back from
    }

    private fun render() {
        content.removeAllViews()
        val number = number ?: return list()
        person(People.find(this, number) ?: return finish())
    }

    private fun list() {
        val (muted, friends) = People.all(this).partition { it.muted }
        content.addView(pill("From your phone", BLUE, WHITE, R.drawable.ic_call) {
            startActivity(Intent(this, PhoneActivity::class.java))
        })
        if (friends.isEmpty()) content.addView(label(
            "Nobody here yet. Add someone from your phone, or tell Maya what you talked about after your next call.", 18f, INK, 400),
            box(top = 14))
        friends.forEach { f ->
            val cards = when (f.cards.size) {
                0 -> ""
                1 -> "1 thing to say"
                else -> "${f.cards.size} things to say"
            }
            val about = listOf(f.relationship, cards, lastCallText(f.lastCall, System.currentTimeMillis()))
            content.addView(column().apply {
                background = rounded(WHITE, dp(16).toFloat())
                setPadding(dp(18), dp(14), dp(18), dp(14))
                addView(label(f.name, 22f, INK, 700, wide = true))
                addView(label(about.filter { it.isNotEmpty() }.joinToString("  ·  "), 15f, GREY, 400), box(top = 2))
                isFocusable = true
                setOnClickListener { startActivity(Intent(context, PeopleActivity::class.java).putExtra(NUMBER, f.number)) }
            }, box(top = 10))
        }
        if (muted.isEmpty()) return
        content.addView(label("Never asked about", 18f, INK, 700, wide = true), box(top = 30))
        muted.forEach { f ->
            content.addView(row(label(People.nameOf(this, f.number), 17f, INK, 400).apply { layoutParams = box(0, weight = 1f) }).apply {
                addView(pill("Ask again", CREAM, BLUE) {
                    People.delete(this@PeopleActivity, f.number)
                    render()
                }, box(WRAP))
            })
        }
    }

    private fun person(f: Friend) {
        title.text = f.name
        val about = listOf(f.relationship, People.shown(f.number), lastCallText(f.lastCall, System.currentTimeMillis()))
        content.addView(label(about.filter { it.isNotEmpty() }.joinToString("  ·  "), 16f, GREY, 400))
        content.addView(pill("Call ${f.name}", GREEN, WHITE, R.drawable.ic_call) { call(f.number) }, box(top = 14))

        val relationships = listOf("Not set") + RELATIONSHIPS +
            listOfNotNull(f.relationship.takeIf { it.isNotEmpty() && it !in RELATIONSHIPS })
        choose("Who they are to you", relationships, relationships.indexOf(f.relationship)) {
            People.save(this, f.copy(relationship = if (it == 0) "" else relationships[it]))
        }
        val names = (callNames(f.relationship, f.mix.ifEmpty { Server.profile(this, "mix") }) + f.calls).filter { it.isNotEmpty() }.distinct()
        val calls = listOf("Not set") + names + "Type it…"
        choose("What you call them", calls, calls.indexOf(f.calls)) {
            if (it == calls.lastIndex) typeName(f) else People.save(this, f.copy(calls = if (it == 0) "" else calls[it]))
        }
        val mixes = mixChoices(f.mix)
        choose("How you talk with them", mixes, mixes.indexOf(f.mix)) {
            People.save(this, f.copy(mix = if (it == 0) "" else mixes[it]))
        }

        content.addView(label("For next time", 22f, INK, 700, wide = true), box(top = 28))
        if (f.cards.isEmpty()) content.addView(label("Nothing yet.", 17f, GREY, 400), box(top = 6))
        f.cards.forEach { card ->
            content.addView(removable(label(cardText(card), 18f, INK, 400), "Delete this card?") {
                People.save(this, f.copy(cards = f.cards - card))
            }, box(top = 8))
        }

        content.addView(label("What Maya remembers", 22f, INK, 700, wide = true), box(top = 28))
        if (f.memories.isEmpty()) content.addView(label("Nothing yet.", 17f, GREY, 400), box(top = 6))
        // newest first, so how they have been doing reads down the page
        f.memories.asReversed().forEach { m ->
            val day = LocalDate.parse(m.date).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
            content.addView(removable(column().apply {
                addView(row(View(this@PeopleActivity).apply {
                    background = rounded(FEELINGS[m.feeling] ?: LINE, dp(6).toFloat())
                    layoutParams = box(dp(12), dp(12)).apply { marginEnd = dp(8) }
                }, label(if (m.feeling.isEmpty()) day else "$day  ·  seemed ${m.feeling}", 15f, INK, 600)))
                if (m.summary.isNotEmpty()) addView(label(m.summary, 17f, INK, 400), box(top = 3))
            }, "Delete this memory?") { People.save(this, f.copy(memories = f.memories - m)) }, box(top = 8))
        }

        history(f.number)

        content.addView(pill("Add a note", BLUE, WHITE, R.drawable.ic_mic) { startActivity(NoteActivity.open(this, f.number)) }, box(top = 28))
        content.addView(pill("Delete everything about ${f.name}", CREAM, RED) {
            confirm("Delete ${f.name}, with every card and memory? This can’t be undone.") { People.delete(this, f.number) }
        }, box(top = 8))
    }

    private fun typeName(f: Friend) {
        val typed = input("e.g. thatha, acha, sir", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        AlertDialog.Builder(this).setTitle("What you call them").setView(typed)
            .setPositiveButton("Save") { _, _ ->
                typed.text.toString().trim().take(30).let { if (it.isNotEmpty()) People.save(this, f.copy(calls = it)) }
            }.setNegativeButton("Cancel", null).setOnDismissListener { render() }.show()
    }

    /** A drop-down with its label. Choosing redraws the page, so nothing on it holds the old value. */
    private fun choose(name: String, options: List<String>, selected: Int, save: (Int) -> Unit) {
        val start = selected.coerceAtLeast(0)
        val list = picker(options).apply {
            setSelection(start)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) {
                    if (i == start) return
                    save(i)
                    render()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        content.addView(label(name, 15f, INK, 600).apply { labelFor = list.id }, box(top = 18))
        content.addView(list, box(height = dp(54), top = 7))
    }

    /** The last few calls with them, from the phone's own history. */
    private fun history(number: String) {
        val section = column()
        content.addView(section)
        thread {
            val calls = PhoneBook.calls(this).filter { personKey(it.number) == personKey(number) }.take(5)
            runOnUiThread {
                if (calls.isEmpty()) return@runOnUiThread
                section.addView(label("Recent calls", 22f, INK, 700, wide = true), box(top = 28))
                calls.forEach {
                    val day = DateUtils.formatDateTime(this, it.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
                    val length = if (it.seconds >= 60) "  ·  ${it.seconds / 60} min" else ""
                    section.addView(label("${it.kind}  ·  $day$length", 16f, GREY, 400), box(top = 6))
                }
            }
        }
    }

    private fun removable(body: View, question: String, remove: () -> Unit) = row().apply {
        background = rounded(WHITE, dp(16).toFloat())
        setPadding(dp(18), dp(10), dp(6), dp(10))
        addView(body, box(0, weight = 1f))
        addView(iconButton(R.drawable.ic_delete, GREY, "Delete") { confirm(question, remove) }, box(dp(48), dp(48)).apply { gravity = Gravity.TOP })
    }

    private fun confirm(question: String, action: () -> Unit) {
        AlertDialog.Builder(this).setMessage(question).setNegativeButton("Keep", null)
            .setPositiveButton("Delete") { _, _ -> action(); render() }.show()
    }

    companion object {
        const val NUMBER = "number"
    }
}
