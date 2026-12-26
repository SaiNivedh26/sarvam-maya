package com.sarvammaya.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateUtils
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import kotlin.concurrent.thread

private const val MOST_SHOWN = 100

/** The phone's call history and contacts. Tapping one adds them to People. */
class PhoneActivity : Activity() {
    private lateinit var search: EditText
    private lateinit var tabs: LinearLayout
    private lateinit var content: LinearLayout
    private var calls = emptyList<PastCall>()
    private var contacts = emptyList<PhoneContact>()
    private var showContacts = false
    private var loaded = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        search = input("Search a name or number", "", InputType.TYPE_CLASS_TEXT)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = render()
        })
        tabs = row()
        content = column()
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_home, EVENING_SKY, label("Your phone", 28f, DUSK, 700, wide = true)))
                addView(column().apply {
                    setPadding(dp(20), dp(20), dp(20), dp(30))
                    addView(tabs)
                    addView(search, box(top = 12))
                    addView(content)
                })
            })
        })
        bars(EVENING_SKY, true, CREAM, true)
        if (PhoneBook.PERMISSIONS.any { !PhoneBook.allowed(this, it) }) requestPermissions(PhoneBook.PERMISSIONS, 1)
    }

    override fun onResume() {
        super.onResume()
        load() // there may have been a call, or a permission granted
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) = load()

    private fun load() {
        render()
        thread {
            val history = PhoneBook.calls(this)
            val people = PhoneBook.contacts(this)
            runOnUiThread {
                calls = history
                contacts = people
                loaded = true
                render()
            }
        }
    }

    private fun render() {
        tabs.removeAllViews()
        listOf("Recent calls", "Contacts").forEachIndexed { index, name ->
            val on = (index == 1) == showContacts
            tabs.addView(pill(name, if (on) BLUE else WHITE, if (on) WHITE else BLUE) {
                showContacts = index == 1
                render()
            }, box(0, weight = 1f).apply { marginStart = if (index == 1) dp(10) else 0 })
        }
        content.removeAllViews()
        if (PhoneBook.PERMISSIONS.any { !PhoneBook.allowed(this, it) }) {
            content.addView(label("Allow contacts and call history to see them here.", 17f, INK, 400), box(top = 14))
            content.addView(pill("Allow", BLUE, WHITE) { requestPermissions(PhoneBook.PERMISSIONS, 1) }, box(top = 10))
        }
        val wanted = search.text.toString().trim()
        val digits = wanted.filter { it.isDigit() }
        fun matches(name: String, number: String) = wanted.isEmpty() || name.contains(wanted, ignoreCase = true) ||
            (digits.isNotEmpty() && number.filter { it.isDigit() }.contains(digits))

        if (showContacts) {
            contacts.filter { matches(it.name, it.number) }.take(MOST_SHOWN).forEach {
                entry(it.name, it.number, People.shown(it.number))
            }
        } else {
            val now = System.currentTimeMillis()
            calls.filter { matches(it.name, it.number) }.take(MOST_SHOWN).forEach {
                val name = it.name.ifEmpty { PhoneBook.nameOf(this, it.number).orEmpty() }
                val time = DateUtils.getRelativeTimeSpanString(it.at, now, DateUtils.MINUTE_IN_MILLIS)
                entry(name, it.number, "${it.kind}  ·  $time")
            }
        }
        if (loaded && (if (showContacts) contacts.isEmpty() else calls.isEmpty())) {
            content.addView(label("Nothing here.", 17f, GREY, 400), box(top = 14))
        }
    }

    private fun entry(name: String, number: String, about: String) {
        val title = name.ifEmpty { People.shown(number).ifEmpty { "Unknown number" } }
        content.addView(row().apply {
            background = rounded(WHITE, dp(16).toFloat())
            setPadding(dp(18), dp(10), dp(6), dp(10))
            addView(column().apply {
                addView(label(title, 19f, INK, 700))
                addView(label(about, 15f, GREY, 400), box(top = 2))
            }, box(0, weight = 1f))
            if (number.isNotEmpty()) addView(iconButton(R.drawable.ic_call, GREEN, "Call $title") { call(number) }, box(dp(48), dp(48)))
            isFocusable = true
            setOnClickListener { open(title, number) }
        }, box(top = 10))
    }

    private fun open(name: String, number: String) {
        if (personKey(number) == null) {
            Toast.makeText(this, "Maya can’t keep notes for this number.", Toast.LENGTH_SHORT).show()
            return
        }
        val known = People.find(this, number)
        if (known == null) People.save(this, Friend(number, name))
        else if (known.muted) People.save(this, known.copy(muted = false, name = known.name.ifEmpty { name }))
        startActivity(Intent(this, PeopleActivity::class.java).putExtra(PeopleActivity.NUMBER, number))
    }
}
