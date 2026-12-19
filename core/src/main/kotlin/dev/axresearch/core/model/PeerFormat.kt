package dev.axresearch.core.model

/** FR-26: pure helpers for the conversation-peer display string. */
object PeerFormat {
    private val phoneChars = Regex("""^[+\d\s\-().]+$""")

    fun isPhoneNumber(title: String): Boolean {
        val t = title.trim()
        return phoneChars.matches(t) && t.count { it.isDigit() } >= 5
    }

    /** `Name · n1, n2` / `Name` / `number`; null when there is nothing to show. */
    fun display(name: String?, numbers: List<String>): String? {
        val n = name?.trim().orEmpty()
        val nums = numbers.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(3)
        return when {
            n.isNotEmpty() && nums.isNotEmpty() -> "$n · ${nums.joinToString(", ")}"
            n.isNotEmpty() -> n
            nums.isNotEmpty() -> nums.joinToString(", ")
            else -> null
        }
    }

    /** Titles that are clearly not a contact (empty, too long, or the app's own screen names). */
    fun plausibleTitle(title: String?): String? {
        val t = title?.trim() ?: return null
        return if (t.isEmpty() || t.length > 60 || t.contains('\n')) null else t
    }
}
