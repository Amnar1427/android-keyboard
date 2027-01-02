package org.futo.inputmethod.custom.autocorrect

import kotlin.math.abs

/**
 * Lightweight Arabic dialect & orthography engine tailored for everyday
 * Gulf/Saudi colloquial typing alongside high-frequency Modern Standard Arabic (MSA).
 *
 * Design goals:
 * - **Dialect safety:** Authentic Gulf/Saudi/general colloquial words (e.g., `عشان`, `ذحين`,
 *   `وش`, `أبغى`, `مو`, `مب`, `تكفى`) are first-class valid words so autocorrect never
 *   overwrites them into stiff MSA equivalents.
 * - **Non-destructive normalization:** Diacritics, tatweel, alef variants, yaa/alef-maqsura,
 *   and taa-marbuta/haa are folded strictly for lookup keys; displayed canonical words are
 *   never mutated by normalization.
 * - **Hot-path speed:** Pure Kotlin stdlib, zero external dependencies, immutable precomputed
 *   lookup sets and length-bucketed candidate lists for fast Damerau-Levenshtein distance-1
 *   matching with standard Arabic QWERTY adjacency boosting.
 */
object ArabicDialectEngine {

    /**
     * A ranked correction or orthographic normalization candidate for an Arabic word.
     *
     * @property word Preferred display form to show or insert.
     * @property score Higher values indicate stronger confidence.
     * @property isOrthographicNormalization True when [word] is a spelling polish
     *   (e.g., hamza or taa-marbuta) of the same word rather than a typo edit.
     */
    data class DialectSuggestion(
        val word: String,
        val score: Int,
        val isOrthographicNormalization: Boolean
    )

    private data class LexiconEntry(
        val word: String,
        val normalized: String,
        val priority: Int
    )

    private enum class EditKind {
        TRANSPOSITION,
        SUBSTITUTION,
        INSERTION,
        DELETION
    }

    private data class EditMatch(
        val kind: EditKind,
        val index: Int,
        val fromChar: Char = '\u0000',
        val toChar: Char = '\u0000'
    )

    private data class KeyPos(val row: Int, val col: Float)

    private const val TATWEEL = '\u0640'
    private const val SUPERSCRIPT_ALEF = '\u0670'
    private const val TASHKEEL_START = '\u064B'
    private const val TASHKEEL_END = '\u065F'

    // Base scoring constants kept on a simple integer scale for deterministic ranking.
    private const val SCORE_ORTHOGRAPHIC_NORMALIZATION = 1000
    private const val SCORE_TRANSPOSITION = 860
    private const val SCORE_SUBSTITUTION_ADJACENT = 840
    private const val SCORE_SUBSTITUTION_OTHER = 740
    private const val SCORE_INSERTION = 710
    private const val SCORE_DELETION = 700
    private const val SCORE_PREFIXED_STEM_PENALTY = 40

    private const val MAX_ADJACENT_KEY_DIST_SQ = 1.65f
    private const val MIN_STEM_LENGTH = 3
    private const val MIN_PREFIXED_SUGGESTION_LENGTH = 5

    // Ordered longest-first so compound clitics like `وال` or `بال` strip completely in one pass.
    private val CLITIC_PREFIXES = arrayOf(
        "وال", "بال", "فال", "كال", "لل", "ال", "و", "ف", "ب", "ل", "ك"
    )

    // Safe single-pass prefixes that can be stripped and re-attached for orthographic polish.
    private val ORTHO_PREFIXES = arrayOf("وال", "بال", "فال", "كال", "لل", "ال", "و", "ف", "ب", "ل", "ك")

    // Very cautious light suffixes; stem must still match the lexicon directly.
    private val LIGHT_SUFFIXES = arrayOf("ات", "ون", "ين", "ها", "هم", "كم", "نا", "ك", "ي", "ه")

    // Curated 2-letter stems allowed after clitic prefix stripping (e.g., `وبس`, `ولو`, `وفي`, `وحق`).
    // Restricting 2-char stems to a whitelist prevents random 3-letter gibberish from passing.
    private val SHORT_VALID_STEMS: Set<String> = hashSetOf(
        "في", "من", "عن", "مع", "بس", "لو", "كم", "كل", "قد", "هل",
        "لا", "ما", "لم", "لن", "ان", "هو", "هي", "هم", "بي", "لي",
        "له", "بك", "لك", "به", "حق", "مو", "مب", "وش", "جد", "صج",
        "دم", "يد", "اب", "ام", "اخ", "رب", "بر", "حر", "شر", "سر",
        "رد", "حد", "سد", "عد", "مد", "زد", "خذ", "قل", "نم", "قم",
        "بع", "ضع", "رح", "جا", "حب", "حل", "خط", "حظ", "سن", "ظن",
        "فن", "بن", "نت", "كف", "صف", "رف", "لف", "ضد", "نص", "قص",
        "حس", "مس", "شو", "يا", "ها", "حي", "صح", "فك", "زي", "اي"
    )

    // Standard Arabic PC/mobile QWERTY key coordinates with staggered row offsets
    // so both horizontal and diagonal/vertical neighbor slips receive a boost.
    private val KEY_POSITIONS: Map<Char, KeyPos> = buildMap {
        val row0 = charArrayOf('ض', 'ص', 'ث', 'ق', 'ف', 'غ', 'ع', 'ه', 'خ', 'ح', 'ج', 'د')
        row0.forEachIndexed { col, ch -> put(ch, KeyPos(0, col.toFloat())) }

        val row1 = charArrayOf('ش', 'س', 'ي', 'ب', 'ل', 'ا', 'ت', 'ن', 'م', 'ك', 'ط')
        row1.forEachIndexed { col, ch -> put(ch, KeyPos(1, col + 0.3f)) }

        // Note: `لا` sits between `ر` and `ى` on the standard Arabic layout; keep the gap
        // so `ر` and `ى` are not falsely treated as horizontal neighbors.
        put('ئ', KeyPos(2, 0.8f))
        put('ء', KeyPos(2, 1.8f))
        put('ؤ', KeyPos(2, 2.8f))
        put('ر', KeyPos(2, 3.8f))
        put('ى', KeyPos(2, 5.8f))
        put('ة', KeyPos(2, 6.8f))
        put('و', KeyPos(2, 7.8f))
        put('ز', KeyPos(2, 8.8f))
        put('ظ', KeyPos(2, 9.8f))

        // Map alef variants onto the `ا` physical key for raw-character checks.
        put('أ', KeyPos(1, 5.3f))
        put('إ', KeyPos(1, 5.3f))
        put('آ', KeyPos(1, 5.3f))
        put('ٱ', KeyPos(1, 5.3f))
    }

    /**
     * High-frequency Gulf/Saudi and everyday colloquial Arabic lexicon (~780 surface forms).
     * Both common hamza/taa-marbuta spellings used in natural chat are kept valid so
     * dialect words are never erroneously flagged or overwritten.
     */
    private val GULF_COLLOQUIAL_WORDS: List<String> = listOf(
        // Connectors, question words, and negation
        "عشان", "علشان", "منشان", "عشانك", "عشاني", "عشانها", "عشانه", "عشانهم", "عشاننا",
        "ليش", "ليه", "وش", "ايش", "إيش", "شو", "شلون", "وشلون", "وين", "فين",
        "كيف", "متى", "مين", "منو", "لي", "لو", "اذا", "إذا", "لين", "الين", "إلين",
        "مو", "مب", "مهو", "مهي", "ماهو", "ماهي", "ماهم", "مابي", "مابغى", "مبغى",
        "مافي", "مافيه", "مافيش", "ماكو", "مايمدي", "مايحتاج", "ماعندي", "ماعندك", "ماعنده", "ماعندنا",
        "ترا", "ترى", "يعني", "عاد", "اجل", "أجل", "عجل", "والا", "ولا", "برضو", "برضه", "كمان",
        "بس", "كذا", "كذه", "زي", "مثل",

        // Desire, verbs, and everyday actions
        "أبي", "ابي", "أبغى", "ابغى", "ابغا", "يبي", "تبي", "نبي", "يبون",
        "يبغى", "يبغا", "تبغى", "تبغا", "نبغى", "نبغا", "يبغون", "يبغو",
        "ابيه", "ابيها", "ابيك", "تبيه", "تبيها", "تبيك", "نبيه", "نبيها",
        "ودي", "ودك", "وده", "ودها", "ودنا", "ودهم", "بدي", "بدك", "بده",
        "شوف", "تشوف", "يشوف", "نشوف", "اشوف", "أشوف", "شفت", "شفته", "شاف",
        "اسمع", "تسمع", "يسمع", "نسمع", "سمعت", "سمع",
        "اصبر", "تصبر", "صبرت", "صبور",
        "اقول", "أقول", "تقول", "يقول", "نقول", "يقولون", "قلت", "قال", "قالي", "قالك", "قالوا", "قله",
        "سوى", "سويت", "سوي", "نسوي", "تسوي", "يسوي", "يسوون",
        "صار", "صارت", "صرنا", "صرت", "يصير", "تصير", "يصيرون",
        "راح", "راحت", "رحنا", "رحت", "اروح", "أروح", "تروح", "نروح", "يروح", "يروحون",
        "جا", "جيت", "جينا", "جاي", "جاية", "جايه", "اجي", "أجي", "تجي", "يجي", "نجي",
        "طلع", "طلعت", "طلعنا", "اطلع", "أطلع", "تطلع", "نطلع", "يطلع",
        "دخل", "دخلت", "ادخل", "أدخل", "تدخل", "ندخل", "يدخل",
        "رجع", "رجعت", "ارجع", "أرجع", "ترجع", "نرجع", "يرجع",
        "خذ", "اخذ", "أخذ", "خذت", "تاخذ", "ياخذ", "ناخذ",
        "جاب", "جابت", "جيب", "تجيب", "يجيب", "نجيب", "جبت",
        "عطني", "عطيني", "اعطني", "أعطني", "يعطي", "تعطي", "اعطي", "أعطي", "نعطي", "عطاه",
        "يمدي", "يمديك", "يمديني", "يمدينا", "يمديهم",
        "امش", "مشينا", "يمشي", "تمشي", "امشي", "أمش", "مشي", "مشى",
        "تعال", "تعالي", "تعالوا", "خل", "خلني", "خله", "خلها", "خلنا", "خلك",
        "حط", "حطيت", "يحط", "تحط", "نحط", "شل", "شلت", "يشيل", "تشيل",
        "دق", "دقيت", "يدق", "تدق", "أدق", "ادق", "ارسل", "أرسل", "يرسل", "ترسل", "ارسلت", "أرسلت",
        "اعرف", "أعرف", "تعرف", "يعرف", "نعرف", "عرفت", "مادري", "مدري", "تدري", "يدري", "ندري",
        "احلف", "أحلف", "تمزح", "امزح", "أمزح", "مزح", "اضحك", "أضحك", "يضحك", "ضحك",
        "ماقصر", "مايقصر", "قصرت", "تقصر", "خرب", "انخرب", "خربان", "شغال",

        // Pronouns, possessives, and demonstratives
        "حق", "حقي", "حقك", "حقه", "حقها", "حقنا", "حقهم", "حقتي", "حقتك", "حقته", "حقتها",
        "هذا", "هذي", "هذول", "ذولا", "ذولي", "ذيك", "ذاك",
        "عندي", "عندك", "عنده", "عندها", "عندنا", "عندهم",
        "معاي", "معي", "معك", "معه", "معاها", "معها", "معنا", "معكم", "معهم",
        "فيه", "فيها", "فيني", "فيك", "فينا", "فيهم",
        "علي", "عليك", "عليه", "عليها", "علينا", "عليهم", "ماعليك",
        "لحالي", "لحالك", "لحاله", "لحالها", "لحالنا", "بروحي", "بروحك", "بروحه",
        "نفسي", "نفسك", "نفسه", "نفسها", "نفسنا", "غيري", "غيرك", "غيره", "غيرها",
        "كله", "كلها", "كلنا", "كلهم", "بعضهم",

        // Time, place, quantity, and certainty
        "الحين", "ذحين", "دحين", "بكرة", "بكره", "أمس", "امس", "البارح", "البارحة", "البارحه",
        "بعدين", "قبل", "أول", "اول", "آخر", "اخر", "تالي", "بدري", "متأخر", "متاخر",
        "دايم", "دايما", "دايماً", "وقتها", "ساعتها", "بعدها", "قبلها",
        "شوي", "شوية", "شويه", "واجد", "وايد", "كثير", "كثر", "حيل",
        "مرة", "مره", "مرره", "قليل", "كامل", "طول", "قدام", "ورا", "وراء", "جنب",
        "قريب", "بعيد", "فوق", "تحت", "يمين", "يسار",
        "خلاص", "تمام", "طيب", "ماشي", "اوك", "اوكي", "أوكي", "حاضر",
        "أكيد", "اكيد", "ممكن", "لازم", "مفروض", "المفروض", "يمكن", "احتمال",
        "أصلاً", "اصلا", "أصلا", "فعلا", "فعلاً", "طبعا", "طبعاً", "تقريبا", "تقريباً", "غالبا", "غالباً",
        "صدق", "صج", "جد", "جدي", "الصراحة", "الصراحه", "صراحة", "صراحه", "بصراحة", "بصراحه",
        "بالضبط", "معقول", "معقوله", "معقولة", "مستحيل", "صدقت", "صدقني",

        // Greetings, courtesy, and social phrases
        "والله", "يالله", "يلا", "بالله", "تكفى", "تكفون", "تكفين",
        "هلا", "اهلا", "أهلا", "أهلاً", "اهلين", "أهلين", "مرحبا", "مرحباً", "حياك", "حياكم",
        "سلام", "السلام", "سلامات", "منور", "منورة", "منوره",
        "شخبارك", "اخبارك", "أخبارك", "علومك", "شلونك", "شحالك", "عساك", "عسى",
        "يعطيك", "يعطيكم", "العافية", "العافيه", "يعافيك", "تسلم", "يسلمك", "الله",
        "مشكور", "مشكورة", "مشكوره", "أبشر", "ابشر", "سم", "لبيه", "فديتك",
        "حبيبي", "ياخي", "يخوي", "يالغالي", "ياصاحبي", "أخوي", "اخوي", "أختي", "اختي",
        "امي", "أمي", "ابوي", "أبوي", "اهلي", "أهلي", "عيالي", "الربع", "الشباب", "الجماعة", "الجماعه",
        "آسف", "اسف", "آسفة", "اسفه", "عفوا", "عفواً", "معليش", "ماعليش", "سوري", "معذرة", "معذره",
        "براحتك", "راحتك", "تفضل", "تفضلي", "تفضلوا", "ياليت", "ليت", "ليتني", "ليتك",
        "يهمك", "بسيطه", "بسيطة", "ماش", "الحمدلله", "ماشاءالله", "استغفرالله", "انشاءالله",
        "يسعدك", "يوفقك", "يحفظك", "يجزاك", "جزاك", "بارك", "يبارك",

        // Qualities, feelings, and reactions
        "زين", "حلو", "حلوة", "حلوه", "عادي", "كويس", "كويسة", "كويسه", "ممتاز",
        "رهيب", "رهيبة", "رهيبه", "عجيب", "عجيبة", "عجيبه", "فنان", "أسطوري", "اسطوري",
        "مضبوط", "مزبوط", "سهل", "سهلة", "سهله", "صعب", "صعبة", "صعبه",
        "ثقيل", "خفيف", "غريب", "غريبة", "غريبه", "غالي", "غالية", "غاليه", "رخيص",
        "فاضي", "مشغول", "تعبان", "مريض", "جوعان", "عطشان", "نعسان",
        "زعلان", "فرحان", "مبسوط", "مستانس", "مرتاح", "رايق", "خايف", "متوتر", "معصب",
        "مستعجل", "جاهز", "مستعد", "متأكد", "متاكد", "طفشان", "زهقان", "ضايق", "مضايق", "متضايق",
        "عارف", "داري", "فاهم", "شايف", "سامع", "رايح", "طالع", "داخل", "راجع", "جالس", "قاعد", "نايم", "صاحي",
        "تعبت", "مليت", "طفشت", "زهقت",

        // Everyday life, driving, food, tech, and Saudi cities
        "سيارة", "سياره", "موتر", "بنزين", "بانزين", "كفر", "كفرات", "زيت", "مكينة", "مكينه",
        "قير", "ورشة", "ورشه", "وكالة", "وكاله", "حادث", "زحمة", "زحمه", "مشوار", "موقف", "مواقف", "لفة", "لفه",
        "دوام", "شغل", "شغلة", "شغله", "فكرة", "فكره", "مشكلة", "مشكله", "سالفة", "سالفه", "سوالف",
        "هرجة", "هرجه", "حركة", "حركه", "الزبدة", "الزبده", "طلعة", "طلعه", "كشتة", "كشته",
        "عزيمة", "عزيمه", "جمعة", "جمعه", "سهرة", "سهره", "جلسة", "جلسه", "قعدة", "قعده",
        "جوال", "تلفون", "شاحن", "سلك", "سماعة", "سماعه", "لابتوب", "نت", "مقطع", "رابط", "كود",
        "توصيل", "طلبية", "طلبيه", "مندوب", "شحنة", "شحنه", "فاتورة", "فاتوره", "فلوس", "دراهم", "ريال", "قروش",
        "بيت", "غرفة", "غرفه", "صالة", "صاله", "مطبخ", "حوش", "شباك", "كهرب", "مكيف", "ثلاجة", "ثلاجه",
        "فطور", "غدا", "عشا", "قهوة", "قهوه", "شاي", "شاهي", "موية", "مويه", "ماي", "أكل", "اكل",
        "مطعم", "كوفي", "كافيه", "مول", "سوق", "محل", "بقالة", "بقاله", "صيدلية", "صيدليه",
        "ثوب", "شماغ", "غترة", "غتره", "عقال", "جزمة", "جزمه", "شنطة", "شنطه", "عطر", "هدية", "هديه",
        "دلة", "دله", "فنجان", "بيالة", "بياله", "عزبة", "عزبه", "بر", "بحر", "كورنيش",
        "جدة", "جده", "الرياض", "الدمام", "مكة", "مكه", "المدينة", "المدينه", "الشرقية", "الشرقيه",
        "أبها", "ابها", "الطائف", "الطايف", "الخبر", "ينبع", "تبوك", "حائل", "حايل", "القصيم", "جازان", "نجران"
    )

    /**
     * High-frequency Modern Standard Arabic (MSA) core lexicon (~635 unique surface forms) covering
     * pronouns, prepositions, connectors, auxiliaries, verbs, and everyday/academic/tech nouns.
     */
    private val MSA_CORE_WORDS: List<String> = listOf(
        // Pronouns, demonstratives, and relative pronouns
        "أنا", "انا", "أنت", "انت", "أنتم", "انتم", "أنتما", "نحن", "هو", "هي", "هم", "هما", "هن",
        "هذا", "هذه", "هؤلاء", "ذلك", "تلك", "أولئك", "هنا", "هناك",
        "الذي", "التي", "الذين", "اللذين", "اللتين", "اللواتي", "اللاتي", "ماذا", "لماذا", "أين", "كيف", "متى", "كم",

        // Prepositions, particles, and connectors
        "في", "من", "إلى", "الى", "على", "عن", "مع", "بين", "عند", "لدى", "نحو", "ضد", "حول", "دون", "بدون", "منذ", "حتى",
        "لكن", "ولكن", "لأن", "لان", "لأنه", "لأنها", "بسبب", "حيث", "بينما", "عندما", "كما", "كذلك", "أيضا", "أيضاً",
        "ثم", "أو", "أم", "إذا", "إن", "أن", "لعل", "بل", "غير", "سوى", "إلا", "فقط", "جدا", "جداً",
        "كل", "بعض", "جميع", "معظم", "أكثر", "أقل", "أول", "آخر", "قبل", "بعد", "خلال", "أثناء", "فوق", "تحت", "أمام", "خلف", "داخل", "خارج",
        "نعم", "لا", "لم", "لن", "قد", "هل", "ربما", "غالباً", "دائماً", "أحيانا", "أحياناً", "أبدا", "أبداً", "فورا", "فوراً", "الآن",

        // Auxiliaries and high-frequency verbs
        "كان", "كانت", "كانوا", "يكون", "تكون", "نكون", "أكون", "يكونون", "ليس", "ليست", "ليسوا",
        "يوجد", "توجد", "يجب", "ينبغي", "يمكن", "يمكنك", "يمكننا", "يمكنهم", "يستطيع", "تستطيع", "نستطيع", "أستطيع",
        "يريد", "تريد", "نريد", "أريد", "يعمل", "تعمل", "نعمل", "أعمل", "عمل",
        "يفعل", "تفعل", "نفعل", "أفعل", "يقول", "تقول", "نقول", "أقول", "قال", "قالت",
        "يعلم", "تعلم", "نعلم", "أعلم", "علم", "يعرف", "تعرف", "نعرف", "أعرف", "عرف",
        "يفهم", "تفهم", "نفهم", "أفهم", "فهم", "يعتقد", "تعتقد", "نعتقد", "أعتقد", "أظن",
        "يذهب", "تذهب", "نذهب", "أذهب", "ذهب", "يأتي", "تأتي", "نأتي", "آتي", "جاء",
        "يبدأ", "تبدأ", "نبدأ", "أبدأ", "بدأ", "ينتهي", "تنتهي", "انتهى",
        "يكتب", "تكتب", "نكتب", "أكتب", "كتب", "يقرأ", "تقرأ", "نقرأ", "أقرأ", "قرأ",
        "يبحث", "تبحث", "نبحث", "أبحث", "بحث", "يجد", "تجد", "نجد", "أجد", "وجد",
        "يستخدم", "تستخدم", "نستخدم", "أستخدم", "استخدم", "يختار", "تختار", "اختار",
        "يعطي", "تعطي", "نعطي", "أعطي", "أعطى", "يأخذ", "تأخذ", "نأخذ", "آخذ", "أخذ",
        "يرسل", "ترسل", "نرسل", "أرسل", "يستقبل", "يتلقى", "يتحدث", "أتحدث", "يسمع", "يرى", "أرى",
        "يحاول", "أحاول", "حاول", "يحتاج", "تحتاج", "نحتاج", "أحتاج", "يساعد", "تساعد", "مساعدة",
        "يقدم", "تقدم", "نقدم", "تقديم", "يضيف", "تضيف", "إضافة", "يحفظ", "حفظ", "يحذف", "حذف", "يعدل", "تعديل", "يفتح", "فتح", "يغلق", "إغلاق",
        "يدعم", "تطوير", "تحسين", "إنشاء", "تشغيل", "إرسال", "تحميل", "تحديث", "تثبيت", "تسجيل", "تحقق", "اختيار", "إدارة", "تنظيم",

        // Time and calendar
        "اليوم", "غدا", "غداً", "أمس", "الوقت", "الساعة", "الدقيقة", "الثانية", "الأسبوع", "الشهر", "السنة", "العام",
        "الصباح", "المساء", "الظهر", "العصر", "المغرب", "العشاء", "الليل", "النهار", "الفجر",
        "السبت", "الأحد", "الإثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة",

        // Core nouns: people, society, study, work
        "إنسان", "شخص", "أشخاص", "الناس", "رجل", "امرأة", "طفل", "طالب", "طلاب", "أستاذ", "معلم", "دكتور", "مدير", "موظف", "زميل", "صديق", "عائلة", "أسرة",
        "العمل", "الوظيفة", "المشروع", "المهام", "المهمة", "الشركة", "المكتب", "الفريق", "الاجتماع", "التقرير", "الخطة", "الهدف", "النتيجة", "القرار",
        "الدراسة", "الجامعة", "الكلية", "المدرسة", "الفصل", "المحاضرة", "المادة", "المنهج", "الاختبار", "الامتحان", "الواجب", "الدرجة", "الشهادة", "المكتبة", "الكتاب", "القلم",
        "الحياة", "العالم", "الدولة", "المدينة", "البلد", "المكان", "المنزل", "الطريق", "الشارع", "المستشفى", "المطار", "المتجر", "السوق",
        "الماء", "الطعام", "الهواء", "النار", "الصحة", "الأمان", "السلام", "الخير", "الحق", "الحقيقة", "العلم", "المعرفة", "الخبرة", "المهارة", "التجربة",
        "الفكرة", "الموضوع", "المسألة", "السؤال", "الإجابة", "الجواب", "الحل", "السبب", "الفرق", "الجزء", "النوع", "الشكل", "الطريقة", "الخطوة", "المستوى", "القيمة", "السعر", "العدد", "الرقم", "الاسم", "العنوان", "التاريخ", "الوصف", "التفاصيل", "المعلومات", "البيانات",

        // Core nouns: technology and devices
        "النظام", "التطبيق", "البرنامج", "الهاتف", "الجهاز", "الحاسوب", "الشاشة", "الرسالة", "المحادثة", "البريد", "الإلكتروني",
        "الإنترنت", "الشبكة", "الموقع", "الصفحة", "الرابط", "الملف", "المجلد", "الصورة", "الفيديو", "الصوت", "النسخة", "الإعدادات", "الحساب", "الخصوصية", "الميزة", "الخدمة", "التحديث", "البطارية", "الذاكرة", "المعالج", "اللوحة", "المفاتيح", "اللغة", "الكلمة", "النص", "الخط", "الوضع", "المظهر", "التصميم", "السرعة", "الدقة", "الأداء",

        // Unprefixed stems so clitic stripping matches smoothly alongside definite forms
        "عمل", "وظيفة", "مشروع", "مهمة", "شركة", "مكتب", "فريق", "اجتماع", "تقرير", "خطة", "هدف", "نتيجة", "قرار",
        "دراسة", "جامعة", "كلية", "مدرسة", "فصل", "محاضرة", "مادة", "منهج", "اختبار", "امتحان", "واجب", "درجة", "شهادة", "مكتبة", "كتاب", "قلم",
        "نظام", "تطبيق", "برنامج", "هاتف", "جهاز", "حاسوب", "شاشة", "رسالة", "محادثة", "بريد", "شبكة", "موقع", "صفحة", "رابط", "ملف", "مجلد", "صورة", "فيديو", "صوت", "نسخة", "حساب", "ميزة", "خدمة", "تحديث", "بطارية", "ذاكرة", "لغة", "كلمة", "نص", "خط", "تصميم", "سرعة", "دقة", "أداء",
        "سؤال", "إجابة", "جواب", "حل", "سبب", "فرق", "جزء", "نوع", "شكل", "طريقة", "خطوة", "مستوى", "قيمة", "سعر", "عدد", "رقم", "اسم", "عنوان", "تاريخ", "وصف", "معلومة", "بيانات", "وقت", "ساعة", "دقيقة", "يوم", "أسبوع", "شهر", "سنة", "عام", "مكان", "منزل", "طريق", "شارع", "مدينة", "بلد", "دولة", "مطار", "مستشفى", "أحمد", "محمد", "علي", "خالد", "عبدالله", "فهد", "سعود", "فيصل", "عمر", "سالم", "ناصر", "سعد", "سلطان", "سارة", "نورة", "فاطمة", "مريم", "شيء", "أشياء", "كلام", "حديث", "قصة",

        // Common adjectives and adverbs
        "جيد", "جيدة", "ممتاز", "ممتازة", "رائع", "رائعة", "جميل", "جميلة", "كبير", "كبيرة", "صغير", "صغيرة", "جديد", "جديدة", "قديم", "قديمة",
        "طويل", "قصير", "سريع", "بطيء", "قوي", "ضعيف", "سهل", "سهلة", "صعب", "صعبة", "مهم", "مهمة", "ضروري", "ضرورية", "مفيد", "مفيدة",
        "مناسب", "مناسبة", "صحيح", "صحيحة", "خطأ", "واضح", "واضحة", "مختلف", "مختلفة", "مشابه", "خاص", "خاصة", "عام", "عامة", "مجاني", "مفتوح", "مغلق", "متاح", "جاهز", "كامل", "مباشر", "رسمي", "أساسي", "بسيط", "حديث", "ممكن", "مستحيل", "أكيد", "فعلي", "مؤكد", "مبكر", "متأخر"
    )

    /**
     * Hand-curated unambiguous spelling polish map (`normalizedKey -> canonicalWord`).
     *
     * Never add dialect-to-MSA rewrites here (e.g., never rewrite `عشان` -> `من أجل`),
     * and never blindly flip real final `ه` pronouns (`عنده`, `معه`, `حقه`, `فيه`) to `ة`.
     */
    private val CANONICAL_ORTHOGRAPHY: Map<String, String> = mapOf(
        // Clear hamza polish on high-frequency words
        "اكيد" to "أكيد",
        "اصلا" to "أصلاً",
        "ابغي" to "أبغى",
        "ابغا" to "أبغى",
        "اعرف" to "أعرف",
        "ارسل" to "أرسل",
        "احمد" to "أحمد",
        "اخبارك" to "أخبارك",
        "ابشر" to "أبشر",
        "اقول" to "أقول",
        "اشوف" to "أشوف",
        "اطلع" to "أطلع",
        "ادخل" to "أدخل",
        "ارجع" to "أرجع",
        "اخذ" to "أخذ",
        "اعطي" to "أعطي",
        "اريد" to "أريد",
        "اعتقد" to "أعتقد",
        "احاول" to "أحاول",
        "احتاج" to "أحتاج",
        "استطيع" to "أستطيع",
        "اكتب" to "أكتب",
        "اقرا" to "أقرأ",
        "انا" to "أنا",
        "انت" to "أنت",
        "انتم" to "أنتم",
        "الي" to "إلى",
        "اذا" to "إذا",
        "اجل" to "أجل",
        "اول" to "أول",
        "اخر" to "آخر",
        "ايضا" to "أيضاً",
        "امس" to "أمس",
        "احيانا" to "أحياناً",
        "اهلا" to "أهلاً",
        "اهلين" to "أهلين",
        "اسف" to "آسف",
        "اسفه" to "آسفة",
        "اسبوع" to "أسبوع",
        "الاسبوع" to "الأسبوع",
        "الاحد" to "الأحد",
        "الاثنين" to "الإثنين",
        "الاربعاء" to "الأربعاء",
        "الان" to "الآن",
        "الامان" to "الأمان",
        "الاداء" to "الأداء",
        "الارسال" to "الإرسال",
        "الاضافه" to "الإضافة",
        "الاجابه" to "الإجابة",
        "الاعدادات" to "الإعدادات",
        "الانترنت" to "الإنترنت",
        "الالكتروني" to "الإلكتروني",
        "سوال" to "سؤال",
        "السوال" to "السؤال",
        "شي" to "شيء",
        "مسؤل" to "مسؤول",
        "مسول" to "مسؤول",
        "دايما" to "دائماً",
        "تقريبا" to "تقريباً",
        "غالبا" to "غالباً",
        "طبعا" to "طبعاً",
        "فعلا" to "فعلاً",
        "عفوا" to "عفواً",
        "مرحبا" to "مرحباً",
        "متاكد" to "متأكد",
        "متاخر" to "متأخر",
        "ابها" to "أبها",
        "امارات" to "إمارات",
        "الامارات" to "الإمارات",
        "اسطوري" to "أسطوري",
        "اجازه" to "إجازة",
        "اشاره" to "إشارة",

        // Clear taa-marbuta (`ه` -> `ة`) polish on nouns/adjectives (safe, non-pronoun stems)
        "مشكله" to "مشكلة",
        "المشكله" to "المشكلة",
        "فكره" to "فكرة",
        "الفكره" to "الفكرة",
        "سياره" to "سيارة",
        "السياره" to "السيارة",
        "شغله" to "شغلة",
        "الشغله" to "الشغلة",
        "طريقه" to "طريقة",
        "الطريقه" to "الطريقة",
        "صفحه" to "صفحة",
        "الصفحه" to "الصفحة",
        "نسخه" to "نسخة",
        "النسخه" to "النسخة",
        "لغه" to "لغة",
        "اللغه" to "اللغة",
        "كلمه" to "كلمة",
        "الكلمه" to "الكلمة",
        "صوره" to "صورة",
        "الصوره" to "الصورة",
        "ميزه" to "ميزة",
        "الميزه" to "الميزة",
        "خدمه" to "خدمة",
        "الخدمه" to "الخدمة",
        "رساله" to "رسالة",
        "الرساله" to "الرسالة",
        "جامعه" to "جامعة",
        "الجامعه" to "الجامعة",
        "مدرسه" to "مدرسة",
        "المدرسه" to "المدرسة",
        "سالفه" to "سالفة",
        "السالفه" to "السالفة",
        "حركه" to "حركة",
        "الحركه" to "الحركة",
        "بكره" to "بكرة",
        "مره" to "مرة",
        "شويه" to "شوية",
        "العافيه" to "العافية",
        "عافيه" to "عافية",
        "صراحه" to "صراحة",
        "الصراحه" to "الصراحة",
        "حقيقه" to "حقيقة",
        "الحقيقه" to "الحقيقة",
        "دقيقه" to "دقيقة",
        "الدقيقه" to "الدقيقة",
        "ساعه" to "ساعة",
        "الساعه" to "الساعة",
        "سنه" to "سنة",
        "السنه" to "السنة",
        "ليله" to "ليلة",
        "الليله" to "الليلة",
        "شركه" to "شركة",
        "الشركه" to "الشركة",
        "مهمه" to "مهمة",
        "المهمه" to "المهمة",
        "وظيفه" to "وظيفة",
        "الوظيفه" to "الوظيفة",
        "محاضره" to "محاضرة",
        "المحاضره" to "المحاضرة",
        "مذاكره" to "مذاكرة",
        "المذاكره" to "المذاكرة",
        "شهاده" to "شهادة",
        "الشهاده" to "الشهادة",
        "مكتبه" to "مكتبة",
        "المكتبه" to "المكتبة",
        "كليه" to "كلية",
        "الكليه" to "الكلية",
        "شاشه" to "شاشة",
        "الشاشه" to "الشاشة",
        "شبكه" to "شبكة",
        "الشبكه" to "الشبكة",
        "بطاريه" to "بطارية",
        "البطاريه" to "البطارية",
        "سماعه" to "سماعة",
        "السماعه" to "السماعة",
        "مكالمه" to "مكالمة",
        "المكالمه" to "المكالمة",
        "فاتوره" to "فاتورة",
        "الفاتوره" to "الفاتورة",
        "طلبيه" to "طلبية",
        "شحنه" to "شحنة",
        "غرفه" to "غرفة",
        "صاله" to "صالة",
        "بقاله" to "بقالة",
        "صيدليه" to "صيدلية",
        "عياده" to "عيادة",
        "ورشه" to "ورشة",
        "وكاله" to "وكالة",
        "زحمه" to "زحمة",
        "قهوه" to "قهوة",
        "عزيمه" to "عزيمة",
        "جمعه" to "جمعة",
        "سهره" to "سهرة",
        "جلسه" to "جلسة",
        "قعده" to "قعدة",
        "كشته" to "كشتة",
        "طلعه" to "طلعة",
        "هديه" to "هدية",
        "شنطه" to "شنطة",
        "جزمه" to "جزمة",
        "نظاره" to "نظارة",
        "جده" to "جدة",
        "مكه" to "مكة",
        "المدينه" to "المدينة",
        "الشرقيه" to "الشرقية",
        "حلوه" to "حلوة",
        "رهيبه" to "رهيبة",
        "عجيبه" to "عجيبة",
        "كويسه" to "كويسة",
        "مشكوره" to "مشكورة",
        "معذره" to "معذرة",
        "بسيطه" to "بسيطة",
        "سهله" to "سهلة",
        "صعبه" to "صعبة",
        "غريبه" to "غريبة",
        "غاليه" to "غالية",
        "معقوله" to "معقولة",
        "الزبده" to "الزبدة",
        "هرجه" to "هرجة"
    )

    // Exact surface forms for fast lookup when diacritics/tatweel are stripped.
    private val RAW_VALID_WORDS: Set<String>
    // Normalized forms for lookup across hamza/taa-marbuta/alef-maqsura variations.
    private val NORMALIZED_VALID_WORDS: Set<String>
    // Pre-bucketed unique candidate entries keyed by normalized length for O(bucket) edit-distance search.
    private val LENGTH_BUCKETS: Map<Int, List<LexiconEntry>>

    init {
        val rawSet = HashSet<String>(GULF_COLLOQUIAL_WORDS.size + MSA_CORE_WORDS.size)
        val normSet = HashSet<String>(GULF_COLLOQUIAL_WORDS.size + MSA_CORE_WORDS.size)
        val bestEntryByWord = LinkedHashMap<String, LexiconEntry>()

        // Higher priority values bias common everyday words over secondary entries.
        fun register(word: String, priority: Int) {
            val cleaned = stripMarks(word.trim())
            if (cleaned.isEmpty()) return
            val norm = normalizeArabic(cleaned)
            rawSet.add(cleaned)
            normSet.add(norm)

            val display = cleaned
            val existing = bestEntryByWord[display]
            if (existing == null || priority > existing.priority) {
                bestEntryByWord[display] = LexiconEntry(
                    word = display,
                    normalized = norm,
                    priority = priority
                )
            }
        }

        // Gulf/Saudi colloquial words receive a slight priority bonus to preserve dialect ergonomics.
        GULF_COLLOQUIAL_WORDS.forEach { register(it, priority = 20) }
        MSA_CORE_WORDS.forEach { register(it, priority = 15) }
        CANONICAL_ORTHOGRAPHY.values.forEach { register(it, priority = 25) }

        RAW_VALID_WORDS = rawSet
        NORMALIZED_VALID_WORDS = normSet

        // Deduplicate by normalized key keeping the canonical display form (if any) and highest priority.
        val canonicalByNorm = HashMap<String, LexiconEntry>(bestEntryByWord.size)
        for (entry in bestEntryByWord.values) {
            val isCanonical = CANONICAL_ORTHOGRAPHY[entry.normalized] == entry.word
            val current = canonicalByNorm[entry.normalized]
            if (current == null) {
                canonicalByNorm[entry.normalized] = entry
            } else {
                val currentIsCanonical = CANONICAL_ORTHOGRAPHY[current.normalized] == current.word
                if ((isCanonical && !currentIsCanonical) ||
                    (isCanonical == currentIsCanonical && entry.priority > current.priority)
                ) {
                    canonicalByNorm[entry.normalized] = entry
                }
            }
        }

        LENGTH_BUCKETS = canonicalByNorm.values.groupBy { it.normalized.length }
    }

    /**
     * Returns `true` when [word] is non-blank and consists primarily of Arabic letters
     * (ignoring Arabic diacritics/tashkeel and tatweel).
     */
    @JvmStatic
    fun isArabicWord(word: CharSequence): Boolean {
        var arabicLetters = 0
        var otherChars = 0

        for (i in 0 until word.length) {
            val ch = word[i]
            when {
                ch.isWhitespace() || isArabicMarkOrTatweel(ch) -> continue
                isArabicLetter(ch) -> arabicLetters++
                else -> otherChars++
            }
        }

        return arabicLetters > 0 && arabicLetters > otherChars
    }

    /**
     * Returns a normalized comparison/lookup key for [word].
     *
     * Strips tashkeel (`U+064B..U+065F`, `U+0670`) and tatweel (`U+0640`), then folds:
     * - `أ إ آ ٱ` -> `ا`
     * - `ى` -> `ي`
     * - `ؤ` -> `و`
     * - `ئ` -> `ي`
     * - `ة` -> `ه`
     *
     * Use ONLY for lookup/comparison keys — never overwrite displayed user text with this value.
     */
    @JvmStatic
    fun normalizeArabic(word: CharSequence): String {
        if (word.isEmpty()) return ""
        val sb = StringBuilder(word.length)
        for (i in 0 until word.length) {
            val ch = word[i]
            if (isArabicMarkOrTatweel(ch)) continue
            sb.append(
                when (ch) {
                    'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                    'ى' -> 'ي'
                    'ؤ' -> 'و'
                    'ئ' -> 'ي'
                    'ة' -> 'ه'
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    /**
     * Returns `true` when [word] matches the curated Gulf/Saudi colloquial or MSA lexicon,
     * either directly or after cautious Arabic clitic prefix (and light suffix) stripping.
     */
    @JvmStatic
    fun isKnownValidWord(word: CharSequence): Boolean {
        if (!isArabicWord(word)) return false
        val cleaned = stripMarks(word.toString().trim())
        if (cleaned.isEmpty()) return false

        if (cleaned in RAW_VALID_WORDS) return true

        val norm = normalizeArabic(cleaned)
        if (norm in NORMALIZED_VALID_WORDS) return true

        // Try stripping the longest matching clitic prefix first.
        for (prefix in CLITIC_PREFIXES) {
            if (norm.startsWith(prefix)) {
                val stem = norm.substring(prefix.length)
                if (isValidStem(stem)) return true
                if (matchesLightSuffix(stem)) return true
            }
        }

        // Finally try light suffixes directly on the unprefixed normalized word.
        return matchesLightSuffix(norm)
    }

    /**
     * Returns the preferred Arabic orthography for [word] when it clearly differs from a
     * canonical hamza or taa-marbuta spelling (e.g., `مشكله` -> `مشكلة`, `اكيد` -> `أكيد`),
     * or `null` if no unambiguous polish applies.
     *
     * Never returns a string identical to the trimmed input, and never rewrites authentic
     * Gulf/Saudi colloquial words into MSA.
     */
    @JvmStatic
    fun canonicalOrthographyFor(word: CharSequence): String? {
        val raw = word.toString().trim()
        if (raw.isEmpty() || !isArabicWord(raw)) return null

        val norm = normalizeArabic(raw)
        if (norm.isEmpty()) return null

        CANONICAL_ORTHOGRAPHY[norm]?.let { canonical ->
            return if (canonical != raw) canonical else null
        }

        // Allow safe prefix preservation when the stem itself has a canonical spelling
        // (e.g., `والمشكله` -> `والمشكلة`, `بالمكتبه` -> `بالمكتبة`).
        // Restrict to taa-marbuta (`ه` -> `ة`) changes so prefixes do not alter hamza rules unexpectedly.
        val rawClean = stripMarks(raw)
        for (prefix in ORTHO_PREFIXES) {
            if (norm.startsWith(prefix) && rawClean.startsWith(prefix)) {
                val stemNorm = norm.substring(prefix.length)
                if (stemNorm.length < MIN_STEM_LENGTH) continue
                val stemCanonical = CANONICAL_ORTHOGRAPHY[stemNorm] ?: continue
                if (stemNorm.endsWith('ه') && stemCanonical.endsWith('ة')) {
                    val rebuilt = prefix + stemCanonical
                    return if (rebuilt != raw) rebuilt else null
                }
            }
        }

        return null
    }

    /**
     * Suggests up to [maxResults] ranked Arabic corrections for [rawWord].
     *
     * Ordering:
     * 1. Canonical orthographic normalization (`isOrthographicNormalization = true`), if any.
     * 2. Fast Damerau-Levenshtein distance-1 matches against the length-bucketed lexicon,
     *    boosting substitutions between adjacent keys on a standard Arabic QWERTY layout.
     *
     * Known Gulf/Saudi dialect words without an explicit orthographic polish return an empty
     * list so authentic colloquial typing is never disrupted.
     */
    @JvmStatic
    @JvmOverloads
    fun suggestCorrections(rawWord: CharSequence, maxResults: Int = 3): List<DialectSuggestion> {
        if (maxResults <= 0) return emptyList()
        val raw = rawWord.toString().trim()
        if (raw.isEmpty() || !isArabicWord(raw)) return emptyList()

        val rawClean = stripMarks(raw)
        val queryNorm = normalizeArabic(rawClean)
        if (queryNorm.length < 2) return emptyList()

        val results = ArrayList<DialectSuggestion>(maxResults + 2)
        val seen = HashSet<String>(maxResults + 4)
        seen.add(raw)

        // Step 1: surface unambiguous orthographic polish first (e.g., `مشكله` -> `مشكلة`).
        val canonical = canonicalOrthographyFor(raw)
        if (canonical != null && seen.add(canonical)) {
            results.add(
                DialectSuggestion(
                    word = canonical,
                    score = SCORE_ORTHOGRAPHIC_NORMALIZATION,
                    isOrthographicNormalization = true
                )
            )
        }

        // Dialect safety: do not emit noisy edit-distance replacements for valid words.
        if (isKnownValidWord(raw)) {
            return results.take(maxResults)
        }

        // Step 2: distance-1 Damerau-Levenshtein over only length-compatible buckets (L-1..L+1).
        val editCandidates = ArrayList<DialectSuggestion>()
        collectDistanceOneMatches(
            queryRaw = rawClean,
            queryNorm = queryNorm,
            prefixToAttach = "",
            scorePenalty = 0,
            seen = seen,
            out = editCandidates
        )

        // Light fallback for common `ال`-prefixed typos (e.g., `المكتيه` -> `المكتبة`).
        if (rawClean.length >= MIN_PREFIXED_SUGGESTION_LENGTH && queryNorm.startsWith("ال")) {
            val stemRaw = rawClean.substring(2)
            val stemNorm = queryNorm.substring(2)
            if (stemNorm.length >= MIN_STEM_LENGTH) {
                collectDistanceOneMatches(
                    queryRaw = stemRaw,
                    queryNorm = stemNorm,
                    prefixToAttach = "ال",
                    scorePenalty = SCORE_PREFIXED_STEM_PENALTY,
                    seen = seen,
                    out = editCandidates
                )
            }
        }

        editCandidates.sortWith(
            compareByDescending<DialectSuggestion> { it.score }
                .thenBy { it.word }
        )

        for (candidate in editCandidates) {
            if (results.size >= maxResults) break
            results.add(candidate)
        }

        return results.take(maxResults)
    }

    private fun collectDistanceOneMatches(
        queryRaw: String,
        queryNorm: String,
        prefixToAttach: String,
        scorePenalty: Int,
        seen: MutableSet<String>,
        out: MutableList<DialectSuggestion>
    ) {
        val len = queryNorm.length
        for (bucketLen in (len - 1)..(len + 1)) {
            val bucket = LENGTH_BUCKETS[bucketLen] ?: continue
            for (entry in bucket) {
                // Skip exact `ال` double-prefixing when scanning stems.
                if (prefixToAttach.isNotEmpty() && entry.normalized.startsWith("ال")) continue

                val displayWord = if (prefixToAttach.isEmpty()) entry.word else prefixToAttach + entry.word
                if (displayWord in seen) continue

                val edit = damerauLevenshteinDistanceOne(queryNorm, entry.normalized) ?: continue
                val baseScore = when (edit.kind) {
                    EditKind.TRANSPOSITION -> SCORE_TRANSPOSITION
                    EditKind.SUBSTITUTION -> {
                        val isAdjacent = areKeysAdjacent(edit.fromChar, edit.toChar) ||
                            (queryRaw.length == entry.word.length &&
                                edit.index < queryRaw.length &&
                                areKeysAdjacent(queryRaw[edit.index], entry.word[edit.index]))
                        if (isAdjacent) SCORE_SUBSTITUTION_ADJACENT else SCORE_SUBSTITUTION_OTHER
                    }
                    EditKind.INSERTION -> SCORE_INSERTION
                    EditKind.DELETION -> SCORE_DELETION
                }

                seen.add(displayWord)
                out.add(
                    DialectSuggestion(
                        word = displayWord,
                        score = baseScore + entry.priority - scorePenalty,
                        isOrthographicNormalization = false
                    )
                )
            }
        }
    }

    /**
     * Returns an [EditMatch] iff [a] and [b] are at exact Damerau-Levenshtein
     * (optimal string alignment) distance 1; otherwise returns `null`.
     */
    private fun damerauLevenshteinDistanceOne(a: String, b: String): EditMatch? {
        val lenA = a.length
        val lenB = b.length
        val diff = lenA - lenB
        if (diff > 1 || diff < -1) return null

        if (diff == 0) {
            var i = 0
            while (i < lenA && a[i] == b[i]) i++
            if (i == lenA) return null // identical (distance 0)

            // Check adjacent transposition: swap(a[i], a[i + 1]) == b[i..i+1].
            if (i + 1 < lenA && a[i] == b[i + 1] && a[i + 1] == b[i]) {
                var k = i + 2
                while (k < lenA && a[k] == b[k]) k++
                if (k == lenA) return EditMatch(EditKind.TRANSPOSITION, i)
                return null
            }

            // Otherwise check single substitution.
            var k = i + 1
            while (k < lenA && a[k] == b[k]) k++
            return if (k == lenA) {
                EditMatch(EditKind.SUBSTITUTION, i, a[i], b[i])
            } else {
                null
            }
        }

        // Single insertion (lenB == lenA + 1) or deletion (lenA == lenB + 1).
        val shorter = if (diff < 0) a else b
        val longer = if (diff < 0) b else a
        var i = 0
        while (i < shorter.length && shorter[i] == longer[i]) i++
        var k = i
        while (k < shorter.length && shorter[k] == longer[k + 1]) k++
        return if (k == shorter.length) {
            EditMatch(if (diff < 0) EditKind.INSERTION else EditKind.DELETION, i)
        } else {
            null
        }
    }

    private fun areKeysAdjacent(a: Char, b: Char): Boolean {
        if (a == b) return false
        val posA = KEY_POSITIONS[a] ?: return false
        val posB = KEY_POSITIONS[b] ?: return false
        if (abs(posA.row - posB.row) > 1) return false
        val dx = posA.col - posB.col
        val dy = (posA.row - posB.row).toFloat()
        return (dx * dx + dy * dy) <= MAX_ADJACENT_KEY_DIST_SQ
    }

    private fun isValidStem(stem: String): Boolean {
        if (stem.length >= MIN_STEM_LENGTH && stem in NORMALIZED_VALID_WORDS) return true
        return stem.length == 2 && stem in SHORT_VALID_STEMS
    }

    private fun matchesLightSuffix(word: String): Boolean {
        for (suffix in LIGHT_SUFFIXES) {
            if (word.endsWith(suffix)) {
                val stem = word.substring(0, word.length - suffix.length)
                if (stem.length < MIN_STEM_LENGTH) continue
                if (stem in NORMALIZED_VALID_WORDS) return true
                // Handle sound feminine plural `ات` on taa-marbuta nouns (e.g., `سيارات` -> `سياره`).
                if (suffix == "ات" && (stem + "ه") in NORMALIZED_VALID_WORDS) return true
            }
        }
        return false
    }

    private fun stripMarks(input: String): String {
        var needsStrip = false
        for (i in input.indices) {
            if (isArabicMarkOrTatweel(input[i])) {
                needsStrip = true
                break
            }
        }
        if (!needsStrip) return input

        val sb = StringBuilder(input.length)
        for (i in input.indices) {
            val ch = input[i]
            if (!isArabicMarkOrTatweel(ch)) sb.append(ch)
        }
        return sb.toString()
    }

    private fun isArabicMarkOrTatweel(ch: Char): Boolean {
        return ch == TATWEEL || ch == SUPERSCRIPT_ALEF || ch in TASHKEEL_START..TASHKEEL_END
    }

    private fun isArabicLetter(ch: Char): Boolean {
        return ch in '\u0621'..'\u063A' || ch in '\u0641'..'\u064A' || ch == '\u0671'
    }
}
