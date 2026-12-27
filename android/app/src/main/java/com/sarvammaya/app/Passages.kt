package com.sarvammaya.app

/** The cloned voice has no mood setting: it copies the mood of its recording. So each mood gets its own take. */
class Mood(val key: String, val name: String, val how: String)

val MOODS = listOf(
    Mood("everyday", "Everyday", "The way you pick up a friend’s call. This is the one Maya uses most. Don’t read it out: say it your own way, she copies how you say it."),
    Mood("lively", "Lively", "You have great news. Go loud, laugh, talk fast, and use your own words. Maya uses it when they’re happy."),
    Mood("soft", "Soft", "Someone you love had a bad day. Slow and warm. Maya uses it when they’re low."),
)

/** Everyday moments the owner answers in their own words, so Maya learns how they talk. New ones go at the end: answers are kept by position. */
val SITUATIONS = listOf(
    "They ask if you have eaten", "They had a rough day at work", "They ask you to come over this weekend",
    "They ask what you’re up to", "They just got great news", "They say they miss you",
    "They’re annoyed you didn’t call back", "They tell you some juicy gossip", "They have a fever",
    "They ask a favour you can’t do right now", "You couldn’t hear what they said", "You have to hang up now",
)

/** The mood each moment is answered in, so a lively answer goes into her lively voice. */
fun moodOf(moment: Int) = when (moment) {
    4, 7 -> "lively"
    1, 5, 8 -> "soft"
    else -> "everyday"
}

/** The same, for how someone seemed on a call. */
fun moodOf(feeling: String) = when (feeling) {
    "happy", "excited" -> "lively"
    "", "calm" -> "everyday"
    else -> "soft"
}

/** Something to say aloud, spelled in English letters and mixed the way people talk: everyday, lively, soft. */
val PASSAGES = mapOf(
    "en-IN" to listOf(
        "Hey, how’s it going? I was just thinking about you! Honestly it’s been such a long week, but it’s all good now. Wait, did you eat? Tell me, what’s new at home? Oh nice, that’s really good. Okay, I’ll call you again this weekend, yeah?",
        "Hey hey, guess what! I got the job! I’m serious! I still can’t believe it, everyone at home is going crazy. You have to come over tonight, okay? No excuses! We’re getting biryani, and you’re paying for the cake!",
        "Oh no, what happened? Hey, it’s okay. I’m right here. Don’t worry about work now, just drink some water and lie down for a bit. It’ll get better, slowly. I’ll call you at night and we’ll talk properly, okay?",
    ),
    "ta-IN" to listOf(
        "Hello, enna panra? Naan ippo dhaan unna pathi think pannitu irundhen. Indha week semma busy, aana ellam okay dhaan. Saptiya? Veetla enna special? Super! Seri, naan weekend call panren, okay va?",
        "Dei, matter theriyuma? Enakku andha job kedachiduchu! Serious ah dhaan solren! Ennala innum namba mudiyala, veetla ellarum semma happy. Nee innaiku night kandippa varanum, okay? Biryani en treat, cake un selavu!",
        "Ayyo, enna aachu? Paravala vidu, naan irukken la. Ippo work pathi yosikkadha, konjam thanni kudichitu rest edu. Ellam mella seri aayidum. Naan night call panren, appo nidhaanama pesalam, seriya?",
    ),
    "ml-IN" to listOf(
        "Hello, enthokke und vishesham? Njan ippo ninne patti think cheythathe ullu. Ee week bhayankara busy aayirunnu, pakshe ellam okay aanu. Food kazhicho? Veettil entha special? Super! Sheri, njan weekend vilikkaam, okay?",
        "Eda, nee arinjo? Enikk aa job kitti! Sathyam aayittum! Enikk ippozhum vishwasikkan pattunnilla, veettil ellarum full happy aa. Nee innu night urappayittum varanam, ketto? Biryani ente vaka, cake ninte chelavu!",
        "Ayyo, entha patti? Saaramilla ketto, njan ivide undallo. Ippo work ne patti onnum aalochikkanda, kurach vellam kudichitt rest edukk. Ellam pathukke sheriyaakum. Njan night vilikkaam, appo samsaarikkaam, okay?",
    ),
    "hi-IN" to listOf(
        "Hello, kya chal raha hai? Main abhi tumhare baare mein hi soch raha tha. Yeh week bahut busy tha, par sab okay hai. Khana khaya? Ghar pe kya special hai? Super! Chalo, main weekend pe call karta hoon, okay?",
        "Arre suno na, pata hai kya hua? Mujhe woh job mil gayi! Sach mein! Abhi tak yakeen nahi ho raha, ghar pe sab itne khush hain. Tum aaj raat pakka aa rahe ho, samjhe? Biryani meri taraf se, cake tumhari taraf se!",
        "Arre, kya hua? Koi baat nahi, main hoon na. Abhi work ke baare mein mat socho, thoda paani piyo aur rest karo. Sab dheere dheere theek ho jayega. Main raat ko call karta hoon, tab aaram se baat karte hain, okay?",
    ),
    "te-IN" to listOf(
        "Hello, em chesthunnav? Nenu ippude nee gurinchi think chesthunna. Ee week chala busy ga undi, kaani antha okay. Tinnava? Intlo enti special? Super! Sare, nenu weekend call chestha, okay na?",
        "Hey, neeku telusa? Naaku aa job vachesindi! Nijam ga! Naake inka nammakam kudaratledu, intlo andaru full happy. Nuvvu ee roju night pakka raavali, sarena? Biryani naa treat, cake nee kharchu!",
        "Ayyo, em aindi? Parledu le, nenu unna kada. Ippudu work gurinchi aalochinchaku, konchem neellu taagi rest teesko. Anni mellaga set aipothayi. Nenu night call chestha, appudu matladukundam, sarena?",
    ),
    "kn-IN" to listOf(
        "Hello, en madtidiya? Naanu iga taane nin bagge think madtidde. Ee week tumba busy ittu, aadre ella okay. Oota aayta? Maneli enu special? Super! Sari, naanu weekend call madtini, okay na?",
        "Ey, vishya gotta? Nange aa job siktu! Nijvaglu! Nange innu nambokke aagtilla, maneli ellaru full khushi. Neenu ivattu night pakka barbeku, aayta? Biryani nan kadeinda, cake nin kadeinda!",
        "Ayyo, en aaytu? Parvagilla bidu, naan idini alva. Iga work bagge yochne madbeda, swalpa neer kudidu rest maadu. Ella nidhaanakke sari hogutte. Naanu night call madtini, aaga maatadona, sarina?",
    ),
    "bn-IN" to listOf(
        "Hello, ki korcho? Ami ekhoni tomar kotha bhabchilam. Ei week ta khub busy chilo, kintu shob okay. Kheyecho? Barite ki special? Super! Accha, ami weekend e call korbo, okay?",
        "Ei shono, jano ki hoyeche? Ami oi job ta peye gechi! Shotti bolchi! Amar ekhono bishwash hocche na, barite shobai khub khushi. Tumi aaj raate pakka ashbe, bujhle? Biryani amar, cake tomar!",
        "Ish, ki holo? Kono byapar na, ami achi toh. Ekhon work niye bhebo na, ektu jol kheye rest nao. Shob aste aste thik hoye jabe. Ami raate call korbo, tokhon bhalo kore kotha bolbo, okay?",
    ),
)
