// What can be opened in the place and the note of an event. Nothing here needs Android.
package calendar.app.data

enum class LinkKind { WEB, MAIL, PHONE, MAP }

// range: where it stands in the text. target: the address, the number, or what to look for on the map.
data class Link(val range: IntRange, val kind: LinkKind, val target: String)

// Each one is a part of its own on the screen
private const val MOST_LINKS = 100

// All of them begin only at the start of a word and have a greatest length, so a very long text without spaces takes no time.
// No \w and \d: on a phone they are the letters of all languages, in tests only a to z.

// Only web pages: a file from somebody else must not start anything else. "meet.example.com/abc" needs the slash, without it
// that could be the end of a sentence, or the name of a file.
private val Web = Regex(
    """(?<![a-z0-9_@./-])(?:https?://|www\.|(?:[a-z0-9-]{1,63}\.){1,8}[a-z]{2,24}/)[^\s\u00A0<>"、。，！？「」『』（）【】]{1,2000}""", RegexOption.IGNORE_CASE,
)
private val Mail = Regex("""(?<![a-z0-9_.+-])[a-z0-9_.+-]{1,64}@(?:[a-z0-9-]{1,63}\.){1,8}[a-z]{2,24}(?![a-z0-9_-])""", RegexOption.IGNORE_CASE)

// With + or 0 at the start, or as in America: (555) 123-4567. Not in the middle of 1.050 or 10:00.
private val Phone = Regex(
    """(?<![A-Za-z0-9_+/-])(?<![0-9][.,:])(?:(?:\+|0(?!00))[0-9][0-9 ()/-]{5,18}[0-9]|\(?[0-9]{3}\)?[ -][0-9]{3}-[0-9]{4})(?![A-Za-z0-9_/-])""",
)

// What begins like this is a date or a time: 04-01-2027, 04 01 2027, 04/01, 0900 - 1700
private val NoPhone = Regex(
    """[0-9]{1,2}([-/])[0-9]{1,2}\1[0-9]{2,4}(?![0-9])|[0-9]{1,2} [0-9]{1,2} (?:19|20)[0-9]{2}(?! ?[0-9])|[0-9]{1,2}[-/][0-9]{1,2}(?![0-9/-])|[0-9]{4} ?- ?[0-9]{4}(?![0-9])""",
)

private val Scheme = Regex("https?://", RegexOption.IGNORE_CASE)
private val Host = Regex("""(?:https?://|www\.)?[\p{L}0-9\[].*""", RegexOption.IGNORE_CASE)

fun links(text: String): List<Link> {
    val found = ArrayList<Link>()
    fun add(range: IntRange, kind: LinkKind, target: String) {
        if (found.none { it.range.first <= range.last && range.first <= it.range.last }) found += Link(range, kind, target)
    }
    for (one in Web.findAll(text).take(MOST_LINKS)) {
        val address = withoutEnd(one.value)
        if (!Host.matches(address) || address.endsWith("//")) continue
        // Another address can be inside of it, so only what is at the start counts
        val scheme = Scheme.matchAt(address, 0)?.value
        val target = if (scheme == null) "https://$address" else scheme.lowercase() + address.substring(scheme.length)
        add(one.range.first until one.range.first + address.length, LinkKind.WEB, target)
    }
    for (one in Mail.findAll(text).take(MOST_LINKS)) add(one.range, LinkKind.MAIL, one.value)
    for (one in Phone.findAll(text).take(MOST_LINKS)) {
        if (NoPhone.matchesAt(one.value, 0)) continue
        // "+358 (0)40": the 0 is only for calls inside the country
        val number = (if (one.value.startsWith('+')) one.value.replace("(0)", "") else one.value).filter { it == '+' || it in '0'..'9' }
        if (number.count { it != '+' } in 7..15) add(one.range, LinkKind.PHONE, number)
    }
    return found.sortedBy { it.range.first }.take(MOST_LINKS)
}

// Where it is: the address of a meeting, or something to look for on the map
fun placeLinks(place: String): List<Link> =
    links(place).filter { it.kind == LinkKind.WEB }.ifEmpty { if (place.isBlank()) emptyList() else listOf(Link(place.indices, LinkKind.MAP, place.trim())) }

// The point after it belongs to the sentence, and so does a bracket that was opened before it
private fun withoutEnd(address: String): String {
    var end = address.length
    // How many more are closed than opened
    var round = address.count { it == ')' } - address.count { it == '(' }
    var square = address.count { it == ']' } - address.count { it == '[' }
    while (end > 0) {
        when (address[end - 1]) {
            ')' -> if (round-- <= 0) break
            ']' -> if (square-- <= 0) break
            in ".,;:!?'*_’”»…" -> Unit
            else -> break
        }
        end--
    }
    return address.substring(0, end)
}
