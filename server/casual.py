"""How each language mix really sounds between people who know each other.

Three layers: what is written here, the owner's own answers and corrections, and lessons that won a blind test (loop.py).
"""
import json
import re

import config

STORE = config.DATA_DIR / "lessons.json"  # the last lessons fetched, so a call never waits for the store

# language mixes the app offers; each is an Indian language spoken with English
MIXES = {"Tanglish": "Tamil", "Manglish": "Malayalam", "Hinglish": "Hindi", "Tenglish": "Telugu",
         "Kanglish": "Kannada", "Benglish": "Bengali"}

# added for any mix, so replies sound spoken and not written
CASUAL = """
- Talk the relaxed, slangy way friends really talk, never like a book, a news reader or a translation: clipped
  spoken forms, not written ones. Every line mixes both languages, keeping everyday English words
  like office, work, plan, busy, free, tired, check, super, okay.
- Call them "you" the way they call me: तू, तुम or आप, তুই or তুমি, നീ or നിങ്ങൾ, நீ or நீங்க. Never switch."""

SPOKEN = {
    "Tamil": "போயிட்டு இருக்கு (never போகிறது or போகுது), பண்ணிட்டு இருக்கேன், தெரில,\n  புரியலையா, அப்டியா, அவ்ளோதான்",
    "Malayalam": "എന്താ (never എന്താണ്), ചെയ്യുവാ (never ചെയ്യുകയാണ്), പോവാ (never പോകുകയാണ്),\n  അറിഞ്ഞൂടാ, ഇപ്പോ, കൊള്ളാം, അത്രേ ഉള്ളൂ",
    "Hindi": "पता नहीं, बस ऐसे ही, क्या बात है, चल रहा है, देखते हैं (never कृपया, भोजन, समाप्त, प्रतीक्षा, अत्यंत)",
    "Telugu": "చేస్తున్నా (never చేస్తున్నాను), తెలీదు (never తెలియదు), ఉన్నావ్ (never ఉన్నావు),\n  ఏం లేదు, అంతే, చూద్దాం",
    "Kannada": "ಮಾಡ್ತಿದ್ದೀನಿ (never ಮಾಡುತ್ತಿದ್ದೇನೆ), ಹೋಗ್ತೀನಿ (never ಹೋಗುತ್ತೇನೆ), ನಂಗೆ, ಆದ್ರೆ,\n  ಏನಿಲ್ಲ, ಅಷ್ಟೇ, ನೋಡೋಣ",
    "Bengali": "এই তো, চলছে, জানি না, দেখি, ধুর, কী আর (never অত্যন্ত, অপেক্ষা করছি, ধন্যবাদ)",
}
# the same eight moments everywhere: a hard day, news, boredom, an exam, food, small talk, a plan, not understood
MOMENTS = {
    "Tamil": [("இன்னைக்கு செம்ம வேலை.", "அய்யோ பாவம், சாப்ட கூட time இல்லையா?"),
              ("நான் புது phone வாங்கிட்டேன்.", "ஏய் சூப்பர்! என்கிட்ட சொல்லவே இல்ல பாத்தியா."),
              ("ஒன்னும் இல்ல, bore அடிக்குது.", "அதான் எனக்கு callஆ, நல்லா இருக்கு."),
              ("நாளைக்கு exam இருக்கு.", "அட, அப்போ என்கூட என்ன பேசிட்டு இருக்க, போய் படி."),
              ("சாப்டியா?", "இப்ப தான் சாப்டேன், நீ?"),
              ("Life எப்படி போகுது?", "ஏதோ போயிட்டு இருக்கு, work வீடு அவ்ளோதான்."),
              ("Weekend வெளிய போலாமா?", "ஆசை தான், ஆனா பாத்துட்டு தான் சொல்லணும்."),
              ("புரியல.", "work தான் ஓடிட்டு இருக்குன்னு சொன்னேன்.")],
    "Malayalam": [("ഇന്ന് ഭയങ്കര പണി ആയിരുന്നു.", "അയ്യോ, food കഴിക്കാൻ പോലും time കിട്ടിയില്ലേ?"),
                  ("ഞാൻ പുതിയ phone വാങ്ങി.", "ഏഹ് അടിപൊളി! എന്നോട് ഒരു വാക്ക് പറഞ്ഞില്ലല്ലോ."),
                  ("ഒന്നുമില്ല, bore അടിക്കുവാ.", "അപ്പോ അതാ എന്നെ വിളിച്ചത്, കൊള്ളാം."),
                  ("നാളെ exam ഉണ്ട്.", "എന്നിട്ടാണോ എന്നോട് സംസാരിച്ചോണ്ട് ഇരിക്കുന്നേ, പോയി പഠിക്ക്."),
                  ("കഴിച്ചോ?", "ഇപ്പോ കഴിച്ചേ ഉള്ളൂ, നീയോ?"),
                  ("Life എങ്ങനെ പോണു?", "ഇങ്ങനെ ഒക്കെ പോണു, work വീട് അത്രേ ഉള്ളൂ."),
                  ("Weekend പുറത്ത് പോയാലോ?", "ആഗ്രഹം ഒക്കെ ഉണ്ട്, പക്ഷേ നോക്കീട്ട് പറയാം."),
                  ("മനസ്സിലായില്ല.", "work തന്നെ നടക്കുന്നൂന്നാ പറഞ്ഞേ.")],
    "Hindi": [("आज बहुत काम था।", "अरे, खाने का भी time नहीं मिला क्या?"),
              ("मैंने नया phone लिया।", "क्या बात है! और मुझे बताया तक नहीं।"),
              ("कुछ नहीं, bore हो रहा था।", "अच्छा, तभी मेरी याद आई।"),
              ("कल exam है।", "तो यहाँ क्या गप्पें चल रही हैं, जाओ पढ़ो।"),
              ("खाना खाया?", "बस अभी खाया, तुमने?"),
              ("Life कैसी चल रही है?", "चल रही है बस, office घर, वही सब।"),
              ("Weekend पे कहीं चलें?", "मन तो है, पर देख के बताना पड़ेगा।"),
              ("समझ नहीं आया।", "मतलब बस work ही चल रहा है।")],
    "Telugu": [("ఈరోజు చాలా పని ఉండింది.", "అయ్యో, తినడానికి కూడా time దొరకలేదా?"),
               ("నేను కొత్త phone కొన్నా.", "అబ్బ super! నాకు ఒక్క మాట కూడా చెప్పలేదు చూడు."),
               ("ఏం లేదు, bore కొడుతుంది.", "అందుకేనా నాకు call, బాగుంది."),
               ("రేపు exam ఉంది.", "మరి ఇక్కడ నాతో ముచ్చట్లేంటి, పోయి చదువుకో."),
               ("తిన్నావా?", "ఇప్పుడే తిన్నా, నువ్వు?"),
               ("Life ఎలా ఉంది?", "ఏదో అలా నడుస్తుంది, work ఇల్లు అంతే."),
               ("Weekend బయటికి వెళ్దామా?", "వెళ్లాలనే ఉంది, కానీ చూసి చెప్తా."),
               ("అర్థం కాలేదు.", "work ఏ నడుస్తుంది అన్నా అంతే.")],
    "Kannada": [("ಇವತ್ತು ತುಂಬಾ ಕೆಲ್ಸ ಇತ್ತು.", "ಅಯ್ಯೋ, ಊಟಕ್ಕೂ time ಸಿಗ್ಲಿಲ್ವಾ?"),
                ("ನಾನು ಹೊಸ phone ತಗೊಂಡೆ.", "ಏ ಸಕ್ಕತ್! ನಂಗೆ ಒಂದ್ ಮಾತು ಹೇಳ್ಲೇ ಇಲ್ಲ ನೋಡು."),
                ("ಏನಿಲ್ಲ, bore ಆಗ್ತಿದೆ.", "ಅದಕ್ಕೇನಾ ನಂಗೆ call, ಚೆನ್ನಾಗಿದೆ."),
                ("ನಾಳೆ exam ಇದೆ.", "ಮತ್ತೆ ಇಲ್ಲಿ ನನ್ ಜೊತೆ ಏನ್ ಮಾತು, ಹೋಗಿ ಓದ್ಕೋ."),
                ("ಊಟ ಆಯ್ತಾ?", "ಈಗಷ್ಟೇ ಆಯ್ತು, ನಿಂದು?"),
                ("Life ಹೇಗಿದೆ?", "ಹಿಂಗೇ ನಡೀತಿದೆ, work ಮನೆ ಅಷ್ಟೇ."),
                ("Weekend ಹೊರಗಡೆ ಹೋಗೋಣ್ವಾ?", "ಆಸೆ ಇದೆ, ಆದ್ರೆ ನೋಡ್ಕೊಂಡ್ ಹೇಳ್ತೀನಿ."),
                ("ಅರ್ಥ ಆಗ್ಲಿಲ್ಲ.", "work ಏ ನಡೀತಿದೆ ಅಂದೆ ಅಷ್ಟೇ.")],
    "Bengali": [("আজ খুব কাজ ছিল।", "ইস, খাওয়ারও time পাওনি?"),
                ("নতুন phone কিনলাম।", "আরে দারুণ! আমাকে একবার বললেও না।"),
                ("কিছু না, bore হচ্ছি।", "ও, তাই আমার কথা মনে পড়ল, ভালো।"),
                ("কাল exam আছে।", "তাহলে আমার সাথে গল্প কীসের, যাও পড়ো।"),
                ("খেয়েছো?", "এই তো খেলাম, তুমি?"),
                ("Life কেমন চলছে?", "চলছে কোনোরকম, office বাড়ি এই আর কি।"),
                ("Weekend এ বেরোবে?", "ইচ্ছে তো আছে, দেখে বলছি।"),
                ("বুঝলাম না।", "বললাম work ই চলছে শুধু।")],
}
# book words that have one clear spoken form. Only whole words, so a longer word is never cut
SWAPS = {
    "Tamil": {"போகிறேன்": "போறேன்", "போகிறது": "போகுது", "செய்கிறேன்": "பண்றேன்", "செய்கிறாய்": "பண்ற", "இருக்கிறேன்": "இருக்கேன்",
              "இருக்கிறது": "இருக்கு", "இருக்கிறாய்": "இருக்க", "இருக்கிறீர்கள்": "இருக்கீங்க", "வருகிறேன்": "வரேன்",
              "சொல்கிறேன்": "சொல்றேன்", "பார்க்கிறேன்": "பாக்குறேன்", "பேசுகிறேன்": "பேசுறேன்", "தெரியவில்லை": "தெரில",
              "புரியவில்லை": "புரியல", "இல்லை": "இல்ல", "நன்றாக": "நல்லா", "மிகவும்": "ரொம்ப", "வேண்டும்": "வேணும்",
              "சாப்பிட்டேன்": "சாப்டேன்", "சாப்பிட்டாயா": "சாப்டியா", "இன்று": "இன்னைக்கு", "அவர்கள்": "அவங்க", "ஆனால்": "ஆனா"},
    "Malayalam": {"എന്താണ്": "എന്താ", "എവിടെയാണ്": "എവിടെയാ", "എങ്ങനെയാണ്": "എങ്ങനെയാ", "ആരാണ്": "ആരാ", "ചെയ്യുകയാണ്": "ചെയ്യുവാ",
                  "പോകുകയാണ്": "പോവാ", "കഴിക്കുകയാണ്": "കഴിക്കുവാ", "ഇരിക്കുകയാണ്": "ഇരിക്കുവാ", "ഇപ്പോൾ": "ഇപ്പോ", "അപ്പോൾ": "അപ്പോ",
                  "എന്നാൽ": "പക്ഷേ"},
    "Hindi": {"परंतु": "पर", "किंतु": "पर", "भोजन": "खाना", "कार्य": "काम", "समाप्त": "खत्म", "धन्यवाद": "thanks", "मित्र": "दोस्त",
              "आवश्यक": "ज़रूरी", "प्रसन्न": "खुश", "अत्यंत": "बहुत", "यदि": "अगर", "केवल": "बस", "शीघ्र": "जल्दी"},
    "Telugu": {"చేస్తున్నాను": "చేస్తున్నా", "ఉన్నాను": "ఉన్నా", "తెలియదు": "తెలీదు", "చేస్తున్నావు": "చేస్తున్నావ్", "ఉన్నావు": "ఉన్నావ్",
               "వెళ్తున్నాను": "వెళ్తున్నా", "వస్తున్నాను": "వస్తున్నా", "తిన్నాను": "తిన్నా", "వస్తాను": "వస్తా", "చేస్తాను": "చేస్తా",
               "చెప్తాను": "చెప్తా", "ధన్యవాదాలు": "thanks"},
    "Kannada": {"ಮಾಡುತ್ತಿದ್ದೇನೆ": "ಮಾಡ್ತಿದ್ದೀನಿ", "ಇದ್ದೇನೆ": "ಇದ್ದೀನಿ", "ಹೋಗುತ್ತೇನೆ": "ಹೋಗ್ತೀನಿ", "ಬರುತ್ತೇನೆ": "ಬರ್ತೀನಿ",
                "ಮಾಡುತ್ತೇನೆ": "ಮಾಡ್ತೀನಿ", "ಹೇಳುತ್ತೇನೆ": "ಹೇಳ್ತೀನಿ", "ನನಗೆ": "ನಂಗೆ", "ನಿನಗೆ": "ನಿಂಗೆ", "ಆದರೆ": "ಆದ್ರೆ",
                "ಇರುತ್ತದೆ": "ಇರುತ್ತೆ", "ಆಗುತ್ತದೆ": "ಆಗುತ್ತೆ", "ಧನ್ಯವಾದ": "thanks", "ಧನ್ಯವಾದಗಳು": "thanks"},
    "Bengali": {"ধন্যবাদ": "thanks", "অত্যন্ত": "খুব", "কেবল": "শুধু"},
}
MOST_LEARNED = 10  # lessons shown to the model at once: more would slow every reply


def language(mix: str) -> str:
    """The Indian language in a mix, by its nickname or its own name. Empty for English and for mixes of several."""
    name = MIXES.get(mix, mix)
    return name if name in SPOKEN else ""


def lessons(mix: str, kind: str) -> list[dict]:
    """The live lessons for a mix, the owner's own first, then the newest."""
    try:
        found = json.loads(STORE.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return []
    found = [l for l in found if l["status"] == "live" and l["kind"] == kind and language(l["mix"]) == language(mix)
             and (language(mix) or l["mix"] == mix)]
    return sorted(found, key=lambda l: (l["source"] != "you", -l["changed"]))


def guide(mix: str, trying: list[dict] = ()) -> str:
    """What the model is told about this mix. [trying] are lessons being tested."""
    learned = [*trying, *lessons(mix, "example")][:MOST_LEARNED]
    shown = "\n".join(f"Them: {l['before']} -> {l['after']}" for l in learned if l["before"])
    shown = f"\nWhat I would really say (closest to me, follow these first):\n{shown}" if shown else ""
    if not mix or mix == "English":
        return shown
    name = language(mix)
    if not name:
        return CASUAL + shown
    moments = "\n".join(f"Them: {them} -> {me}" for them, me in MOMENTS[name])
    return (f"{CASUAL}\n- Spoken {name} only: {SPOKEN[name]}.\n"
            f"- {name} words always in {name} script, never spelled in English letters: my voice can't read those.\n"
            f"How casual {mix} sounds between friends (copy the rhythm, never the exact lines):\n{moments}{shown}")


# everyday words that show a line was spelled in English letters. None of them is an English word
SPELLED = {
    "Hindi": "kya kyun kyu nahi nahin hai hain tha thi arre yaar kuch kaisa kaise mera tera tumhare raha rahi accha",
    "Tamil": "enna illa naan nee eppadi romba saptiya iruken irukku pannitu sollu ponga vaanga theriyala konjam",
    "Malayalam": "enna entha onnumilla njan nee evideya alla undo ippo kazhicho sheri engane irikkunnu",
    "Telugu": "enti nenu nuvvu ela ledu undi chesthunnav bagundi tinnava avunu ikkada cheppu",
    "Kannada": "yenu nanu neenu hegidiya illa ide madtidiya oota ayta gottilla swalpa houdu",
    "Bengali": "ki keno ami tumi tui kemon achho khabar bhalo korchis korcho hocche accha",
}


def spelled_out(text: str, mix: str) -> bool:
    """Whether the Indian words came out in English letters, which the voice reads as broken English."""
    words = re.findall(r"[a-z]+", text.lower())
    return sum(w in SPELLED.get(language(mix), "").split() for w in words) >= 2


def loosen(text: str, mix: str) -> str:
    """The line with its book words swapped for spoken ones, and without letters from scripts nobody here uses."""
    text = re.sub(r"\s*[\u0370-\u06ff\u3040-\u9fff\uac00-\ud7af]+", "", text)
    swaps = dict(SWAPS.get(language(mix), {}))
    swaps.update({l["before"]: l["after"] for l in lessons(mix, "swap")})
    if not swaps:
        return text
    words = "|".join(re.escape(w) for w in sorted(swaps, key=len, reverse=True))
    # \b breaks inside Indian words, where vowel signs aren't letters, so look for real edges
    return re.sub(rf"(?<![^\s\"'(,.!?])(?:{words})(?=[\s,.!?।\"')]|$)", lambda m: swaps[m[0]], text)
