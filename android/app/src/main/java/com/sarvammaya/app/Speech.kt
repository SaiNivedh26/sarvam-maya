package com.sarvammaya.app

/** Ways of talking the owner can pick. The names match the server's. */
val MIXES = listOf(
    "English", "Tanglish", "Manglish", "Hinglish", "Tenglish", "Kanglish", "Benglish", "Tamil", "Hindi", "Malayalam",
)
val RELATIONSHIPS = listOf(
    "Mother", "Father", "Grandparent", "Partner", "Sibling", "Child", "Relative", "Friend", "Colleague", "Manager", "Client",
)

/** The language a voice recording in this mix is mostly in. */
fun cloneCode(mix: String): String = listOf(
    "ta-IN" to listOf("tanglish", "tamil"), "ml-IN" to listOf("manglish", "malayalam"),
    "hi-IN" to listOf("hinglish", "hindi"), "te-IN" to listOf("tenglish", "telugu"),
    "kn-IN" to listOf("kanglish", "kannada"), "bn-IN" to listOf("benglish", "bengali"),
).firstOrNull { (_, names) -> names.any { mix.contains(it, ignoreCase = true) } }?.first ?: "en-IN"

/** What people saved before mixes stored: a language code. English was the unchosen default. */
fun mixFromCode(code: String): String = when (code) {
    "hi-IN" -> "Hindi"
    "ta-IN" -> "Tamil"
    "ml-IN" -> "Malayalam"
    else -> ""
}

/** The choices for one person: the owner's own way first, and whatever is already saved. */
fun mixChoices(current: String): List<String> =
    listOf("Same as mine") + MIXES + listOfNotNull(current.takeIf { it.isNotEmpty() && it !in MIXES })
