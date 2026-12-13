package com.pulsesweeper.i18n

import com.pulsesweeper.core.Difficulty
import java.util.Locale

/**
 * Every user-visible string, English + Persian side by side. `%s` placeholders are filled by [Strings.fmt];
 * numbers passed to it are localized (Persian digits and separators in [Language.FA]).
 */
internal enum class Str(val en: String, val fa: String) {
    TITLE_TOP("PULSE", "مین‌روب"),
    TITLE_SUB("S W E E P E R", "نوستالژی"),
    TAGLINE("Neon minesweeper · offline arcade", "محصولی از غول روب · بازی آفلاین"),

    PLAY("PLAY", "شروع بازی"),
    CONTINUE("CONTINUE", "ادامه بازی"),
    SCORES("Scores", "امتیازها"),
    SOUND("Sound", "صدا"),
    MUTED("Muted", "بی‌صدا"),
    EXIT("Exit", "خروج"),
    MENU("Menu", "منو"),
    RESUME("Resume", "ادامه"),
    RESTART("Restart", "شروع دوباره"),
    PLAY_AGAIN("Play again", "بازی دوباره"),
    TAP_CONFIRM("Tap to confirm", "برای تأیید بزنید"),

    DIFF_EASY("Easy", "آسان"),
    DIFF_MEDIUM("Medium", "متوسط"),
    DIFF_HARD("Hard", "سخت"),
    TAG_EASY("Warm-up ping", "سیگنال گرم‌کن"),
    TAG_MEDIUM("Deep sweep", "جاروی عمیق"),
    TAG_HARD("Full minefield", "میدان مین کامل"),
    CARD_SIZE("%s×%s · %s mines", "%s×%s · %s مین"),
    CARD_POINTS("×%s points", "امتیاز ×%s"),

    INF_NAME("Infinite", "بی‌پایان"),
    INF_TITLE("INFINITE MODE", "حالت بی‌پایان"),
    INF_SUB("Endless map · zoom anywhere · auto-saved", "نقشهٔ بی‌پایان · لذت بی‌پایان "),
    INF_CONTINUE("Continue · %s pts · %s sections", "ادامه · %s امتیاز · %s بخش"),
    NEW_MAP("New map", "نقشهٔ جدید"),

    DIG("Dig", "کاوش"),
    FLAG("Flag", "پرچم"),
    HINT_FIRST("First tap is always safe", "اولین ضربه همیشه امن است"),
    HINT_HOLD("Hold to flag · pinch to zoom", "نگه دارید = پرچم · دو انگشت = زوم"),
    INF_HINT_FIRST("Tap anywhere · first tap is safe", "هرجا بزنید · اولین ضربه امن است"),
    INF_HINT("Drag to explore · pinch to zoom", "بکشید تا بگردید · دو انگشت = زوم"),
    COMBO("COMBO ×%s", "کمبو ×%s"),

    PAUSE_TOP("SIGNAL ON HOLD", "سیگنال متوقف شد"),
    PAUSED("PAUSED", "توقف"),
    PAUSE_SUB("Board hidden — no peeking.", "صفحه پنهان است — دزدکی نگاه نکن!"),
    INF_PAUSE_SUB("Map hidden — progress saved.", "نقشه پنهان است — پیشرفت ذخیره شد."),

    OVER_HEAD("%s · %s×%s · %s MINES", "%s · %s×%s · %s مین"),
    INF_OVER_HEAD("∞ INFINITE · %s SECTIONS", "∞ بی‌پایان · %s بخش"),
    SECTOR_CLEARED("SECTOR CLEARED", "منطقه پاکسازی شد"),
    DETONATED("DETONATED", "منفجر شد!"),
    SCORE("SCORE", "امتیاز"),
    NEW_HIGH("🏆  NEW HIGH SCORE · #%s", "🏆  رکورد جدید · #%s"),
    BEST("Best: %s", "بهترین: %s"),
    TIME("TIME", "زمان"),
    BEST_COMBO("BEST COMBO", "بهترین کمبو"),
    CLEARED("CLEARED", "پاکسازی"),
    SECTIONS("SECTIONS", "بخش‌ها"),
    ROW_TILES("Tiles & combos", "خانه‌ها و کمبو"),
    ROW_CLEAR_BONUS("Clear bonus", "پاداش پاکسازی"),
    ROW_SPEED_BONUS("Speed bonus", "پاداش سرعت"),
    ROW_SECTION_BONUS("Section bonus", "پاداش بخش"),
    ROW_REVEALED("Tiles revealed", "خانه‌های بازشده"),

    BOOM("BOOM!", "بوووم!"),
    SECTOR_CLEAR("SECTOR CLEAR!", "منطقه پاک شد!"),
    SECTION_CLEAR("SECTION CLEAR!", "بخش کامل شد!"),
    SECTION_LOCKED("SECTION LOCKED", "بخش قفل شد!"),

    HIGH_SCORES("HIGH SCORES", "رکوردها"),
    ROW_CLEAR("CLEAR %s", "موفق %s"),
    ROW_BOOM("BOOM %s", "انفجار %s"),
    ROW_SECTIONS("%s sections", "%s بخش"),
    CLEAR_SCORES("Clear scores", "پاک کردن رکوردها"),
    PLAY_X("Play %s", "بازی %s"),
}

internal object Strings {

    /** The language currently drawn. Never [Language.AUTO]. */
    @Volatile
    var language: Language = Language.EN
        set(value) {
            field = if (value == Language.AUTO) Language.EN else value
        }

    val isRtl: Boolean get() = language == Language.FA

    fun t(s: Str): String = if (isRtl) s.fa else s.en

    /** Fills the `%s` placeholders; Int/Long arguments are formatted as localized numbers. */
    fun fmt(s: Str, vararg args: Any): String {
        val mapped = Array<Any>(args.size) { i ->
            when (val v = args[i]) {
                is Int -> num(v.toLong())
                is Long -> num(v)
                else -> v.toString()
            }
        }
        return String.format(Locale.US, t(s), *mapped)
    }

    /** 1234567 -> "1,234,567" / "۱٬۲۳۴٬۵۶۷". */
    fun num(n: Long): String = local(String.format(Locale.US, "%,d", n))

    fun num(n: Int): String = num(n.toLong())

    /** Seconds -> "m:ss" with localized digits. */
    fun time(totalSec: Int): String = local("${totalSec / 60}:${(totalSec % 60).toString().padStart(2, '0')}")

    /** 2.5 -> "2.5" / "۲٫۵"; whole numbers drop the decimals. */
    fun combo(c: Float): String =
        local(if (c % 1f == 0f) c.toInt().toString() else String.format(Locale.US, "%.1f", c))

    /** Swaps ASCII digits and separators for their Persian forms when drawing in Persian. */
    fun local(s: String): String {
        if (!isRtl) return s
        val b = StringBuilder(s.length)
        for (ch in s) {
            b.append(
                when (ch) {
                    in '0'..'9' -> '۰' + (ch - '0')
                    ',' -> '٬'
                    '.' -> '٫'
                    else -> ch
                },
            )
        }
        return b.toString()
    }

    fun label(d: Difficulty): String = t(
        when (d) {
            Difficulty.EASY -> Str.DIFF_EASY
            Difficulty.MEDIUM -> Str.DIFF_MEDIUM
            Difficulty.HARD -> Str.DIFF_HARD
        },
    )

    fun tagline(d: Difficulty): String = t(
        when (d) {
            Difficulty.EASY -> Str.TAG_EASY
            Difficulty.MEDIUM -> Str.TAG_MEDIUM
            Difficulty.HARD -> Str.TAG_HARD
        },
    )

    /** Picks the concrete language: a host-forced one wins, then the saved player choice, then the device. */
    fun resolve(requested: Language, saved: Language?, deviceLanguage: String?): Language {
        if (requested != Language.AUTO) return requested
        if (saved != null && saved != Language.AUTO) return saved
        return if (deviceLanguage != null && deviceLanguage.lowercase(Locale.ROOT).startsWith("fa")) Language.FA else Language.EN
    }
}
