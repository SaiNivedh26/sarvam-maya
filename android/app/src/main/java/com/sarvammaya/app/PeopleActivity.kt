package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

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
        if (friends.isEmpty()) content.addView(label(
            "Nobody here yet. After your next call, tell Maya what you two talked about, and they’ll appear here.", 18f, INK, 400))
        friends.forEach { f ->
            val cards = if (f.cards.size == 1) "1 thing to say" else "${f.cards.size} things to say"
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

        content.addView(label("Things to say", 22f, INK, 700, wide = true), box(top = 28))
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

        content.addView(pill("Add a note", BLUE, WHITE, R.drawable.ic_mic) { startActivity(NoteActivity.open(this, f.number)) }, box(top = 28))
        content.addView(pill("Delete everything about ${f.name}", CREAM, RED) {
            confirm("Delete ${f.name}, with every card and memory? This can’t be undone.") { People.delete(this, f.number) }
        }, box(top = 8))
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

    private fun call(number: String) {
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), 1) // the owner taps Call again
            return
        }
        getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), null)
    }

    companion object {
        private const val NUMBER = "number"
    }
}
