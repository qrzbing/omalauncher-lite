package dev.omalauncher.apps

import android.icu.text.Transliterator

private val pinyin by lazy { Transliterator.getInstance("Han-Latin; Latin-ASCII") }
private val wordBreaks = Regex("[^\\p{L}\\p{N}]+")

/** Latin spelling and word initials for OWL app lists, without changing the displayed name. */
fun appPhonetics(
    name: String,
    transliterate: (String) -> String = { pinyin.transliterate(it) },
): Pair<String, String> {
    val latin = if (name.codePoints().anyMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }) transliterate(name) else name
    val words = latin.lowercase().split(wordBreaks).filter { it.isNotEmpty() }
    return words.joinToString("") to words.joinToString("") { it.take(1) }
}
