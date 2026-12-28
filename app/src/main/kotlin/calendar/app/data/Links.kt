// What can be opened in the place and the note of an event. Nothing here needs Android.
package calendar.app.data

enum class LinkKind { WEB, MAIL, PHONE, MAP }

// range: where it stands in the text. target: the address, the number, or what to look for on the map.
data class Link(val range: IntRange, val kind: LinkKind, val target: String)

// Each one is a part of its own on the screen
private const val MOST_LINKS = 100

// All of them begin only at the start of a word and have a greatest length, so a very long text without spaces takes no time.
// Only web pages: a file from somebody else must not start anything else.
private val Web = Regex("""(?<![\w@.-])(?:https?://|www\.)[^\s<>"]{1,2000}""", RegexOption.IGNORE_CASE)

// "meet.example.com/abc". Without the slash it could be the end of a sentence, or the name of a file.
private val BareWeb = Regex("""(?<![\w@./-])(?:[a-z0-9-]{1,63}\.){1,8}[a-z]{2,24}/[^\s<>"]{1,2000}""", RegexOption.IGNORE_CASE)
private val Mail = Regex("""(?<![\w.+-])[\w.+-]{1,64}@(?:[a-z0-9-]{1,63}\.){1,8}[a-z]{2,24}(?![\w-])""", RegexOption.IGNORE_CASE)

// With + or 0 at the start, or as in America: (555) 123-4567
private val Phone = Regex("""(?<![\w+/.,:-])(?:(?:\+|0(?!00))\d[\d ()/-]{5,18}\d|\(?\d{3}\)?[ -]\d{3}-\d{4})(?![\w/-])""")

// 04-01-2027, 0900 - 1700
private val NoPhone = Regex("""\d{1,2}([-/ ])\d{1,2}\1\d{2,4}|\d{4} ?- ?\d{4}""")

private val Host = Regex("""(?:https?://|www\.)?[\p{L}\d\[].*""", RegexOption.IGNORE_CASE)

fun links(text: String): List<Link> {
    val found = ArrayList<Link>()
    fun add(range: IntRange, kind: LinkKind, target: String) {
        if (found.none { it.range.first <= range.last && range.first <= it.range.last }) found += Link(range, kind, target)
    }
    for (form in listOf(Web, BareWeb)) {
        for (one in form.findAll(text).take(MOST_LINKS)) {
            val address = withoutEnd(one.value)
            if (!Host.matches(address) || address.endsWith("//")) continue
            val scheme = address.substringBefore("://", "")
            val target = if (scheme.isEmpty()) "https://$address" else scheme.lowercase() + address.substring(scheme.length)
            add(one.range.first until one.range.first + address.length, LinkKind.WEB, target)
        }
    }
    for (one in Mail.findAll(text).take(MOST_LINKS)) add(one.range, LinkKind.MAIL, one.value)
    for (one in Phone.findAll(text).take(MOST_LINKS)) {
        if (NoPhone.matches(one.value)) continue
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
    while (end > 0) {
        val last = address[end - 1]
        val opening = if (last == ')') '(' else if (last == ']') '[' else null
        val isOver = if (opening == null) last in ".,;:!?'*_’”»…" else address.substring(0, end).let { now -> now.count { it == last } > now.count { it == opening } }
        if (!isOver) break
        end--
    }
    return address.substring(0, end)
}
