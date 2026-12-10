package com.rohitvarma.ringwise.core

/**
 * What an alarm is for, with its soft accent colour. Shared so the phone's badges and the
 * watch's ringing screen colour an alarm the same way. [ALARM] has no category colour.
 */
enum class AlarmCategory(val accentArgb: Long?) {
    ALARM(null),
    MEDICINE(0xFF86EFAC), // mint
    CREAM(0xFFFFC2A8), // peach
    WAKE(0xFFFFB86B), // sunrise
    SLEEP(0xFF9DA8FF), // periwinkle
    WATER(0xFF4FB3FF), // sky
    EXERCISE(0xFFC084FC), // violet
    HEALTH(0xFFFF7A90), // rose
    BILL(0xFFF5D06B), // gold
    PACKAGE(0xFFD6A77A), // kraft
    CHORES(0xFF5EEAD4), // aqua
    PLANT(0xFFA3E05C), // leaf
    PET(0xFFFFA8D2), // bubblegum
    CALL(0xFF7DD3FC), // ice blue
    CAR(0xFFB8C4D6), // steel
}

/**
 * Picks a category from what the alarm says. Rules are checked in order, so more specific
 * intents (calling the pharmacy, a pet's medicine, applying a cream) win over broader ones.
 */
fun suggestAlarmCategory(label: String): AlarmCategory? {
    val text = label.lowercase()
    val words = WORD.findAll(text).map { it.value }.toSet()
    return ICON_RULES.firstOrNull { rule ->
        rule.words.any(words::contains) || rule.phrases.any(text::contains)
    }?.category
}

private class IconRule(
    val category: AlarmCategory,
    val words: Set<String>,
    val phrases: List<String> = emptyList(),
)

private val WORD = Regex("[a-z0-9]+")

private val ICON_RULES = listOf(
    IconRule(
        AlarmCategory.CALL,
        setOf("call", "phone", "message", "text", "email", "mail", "ask", "talk", "reply", "whatsapp"),
    ),
    IconRule(
        AlarmCategory.PET,
        setOf("dog", "dogs", "cat", "cats", "pet", "pets", "puppy", "vet", "leash", "kibble"),
        phrases = listOf("dog treat", "walk the dog", "feed the dog", "feed the cat"),
    ),
    IconRule(
        AlarmCategory.CREAM,
        setOf("apply", "cream", "ointment", "lotion", "gel", "balm", "moisturizer", "sunscreen"),
    ),
    IconRule(
        AlarmCategory.MEDICINE,
        setOf(
            "medicine", "medicines", "medication", "meds", "tablet", "tablets", "pill", "pills",
            "capsule", "capsules", "mg", "dose", "vitamin", "vitamins", "b12", "iron", "fiber",
            "aspirin", "probiotic", "syrup", "antibiotic", "insulin", "inhaler", "supplement",
        ),
    ),
    IconRule(
        AlarmCategory.HEALTH,
        setOf(
            "doctor", "doctors", "dr", "appointment", "dentist", "clinic", "hospital", "therapy",
            "checkup", "glucose", "sugar", "weight", "weigh",
        ),
        phrases = listOf("blood pressure", "check up"),
    ),
    IconRule(AlarmCategory.WAKE, setOf("wake", "morning", "rise"), phrases = listOf("get up")),
    IconRule(AlarmCategory.SLEEP, setOf("sleep", "bed", "bedtime", "nap", "night")),
    IconRule(
        AlarmCategory.BILL,
        setOf(
            "pay", "bill", "bills", "due", "payment", "rent", "invoice", "bank", "insurance",
            "tax", "taxes", "membership", "subscription", "cancel", "renew", "card", "loan",
        ),
        phrases = listOf("credit card", "utility", "$"),
    ),
    IconRule(
        AlarmCategory.PACKAGE,
        setOf(
            "package", "packages", "parcel", "locker", "delivery", "deliver", "return", "fedex",
            "ups", "usps", "dhl", "ship", "order", "buy", "purchase", "shopping", "groceries",
        ),
    ),
    IconRule(
        AlarmCategory.CHORES,
        setOf(
            "washer", "laundry", "clothes", "dishwasher", "dishes", "trash", "garbage", "recycling",
            "clean", "vacuum", "mop", "fold", "soak", "cook",
        ),
    ),
    IconRule(
        AlarmCategory.PLANT,
        setOf("plant", "plants", "garden", "flowers", "lawn", "seeds"),
    ),
    IconRule(AlarmCategory.WATER, setOf("water", "drink", "hydrate", "juice", "bottle")),
    IconRule(
        AlarmCategory.CAR,
        setOf(
            "car", "ev", "drive", "airport", "flight", "leave", "uber", "lyft", "gas", "park",
            "parking", "sedan", "commute", "train", "bus",
        ),
    ),
    IconRule(
        AlarmCategory.EXERCISE,
        setOf("gym", "workout", "exercise", "run", "running", "walk", "yoga", "stretch", "swim", "steps"),
    ),
)
