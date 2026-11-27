package dev.omalauncher.widgets.lang

/** Old Linux drawer keys, including the image references made from them. */
fun isLinuxAppReference(value: String): Boolean {
    val key = value.removePrefix("icon:").removePrefix("mask:")
    return key.startsWith("l:") || key.startsWith("linux:")
}

fun requireAndroidAppReference(value: String) {
    if (isLinuxAppReference(value)) throw WidgetError("unsupported in Android-only OWL: Linux app reference")
}
