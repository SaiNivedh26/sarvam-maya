package com.sarvammaya.app

/** Ways of talking the owner can pick. The names match the server's. */
val MIXES = listOf(
    "English", "Tanglish", "Manglish", "Hinglish", "Tenglish", "Kanglish", "Benglish", "Tamil", "Hindi", "Malayalam",
)
val RELATIONSHIPS = listOf(
    "Mother", "Father", "Grandparent", "Partner", "Sibling", "Child", "Relative", "Friend", "Colleague", "Manager", "Client",
)

/** What people usually call someone, by the language of the mix. The owner can always type their own. */
fun callNames(relationship: String, mix: String): List<String> {
    val at = when (relationship) {
        "Mother" -> 0
        "Father" -> 1
        "Grandparent" -> 2
        "Sibling" -> 3
        "Relative" -> 4
        "Manager", "Client", "Colleague" -> return listOf("Sir", "Madam")
        else -> return emptyList()
    }
    return when (cloneCode(mix)) {
        "ta-IN" -> listOf("அம்மா", "அப்பா", "தாத்தா பாட்டி", "அண்ணா அக்கா", "மாமா அத்தை சித்தப்பா சித்தி")
        "ml-IN" -> listOf("അമ്മ", "അച്ഛാ", "അമ്മൂമ്മ അമ്മമ്മ അപ്പൂപ്പാ മുത്തശ്ശി", "ചേട്ടാ ചേച്ചി", "അമ്മാവാ അമ്മായി")
        "hi-IN" -> listOf("मम्मी माँ", "पापा", "दादी नानी दादा नाना", "भैया दीदी", "चाचा मामा")
        "te-IN" -> listOf("అమ్మా", "నాన్నా", "అమ్మమ్మ నానమ్మ తాతయ్య", "అన్నా అక్కా", "మామయ్య అత్తయ్య")
        "kn-IN" -> listOf("ಅಮ್ಮಾ", "ಅಪ್ಪಾ", "ಅಜ್ಜಿ ಅಜ್ಜ ತಾತ", "ಅಣ್ಣ ಅಕ್ಕ", "ಮಾವ ಅತ್ತೆ")
        "bn-IN" -> listOf("মা", "বাবা", "ঠাকুমা দিদা দাদু", "দাদা দিদি", "কাকা মামা")
        else -> listOf("Mom", "Dad", "Grandma Grandpa", "", "Uncle Aunty")
    }[at].split(" ").filter { it.isNotEmpty() }
}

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
