package app.ultraviolet.settings

/** A choice kept in a settings store by its [name]; [default] where nothing, or something this version doesn't know, is stored. */
internal inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
    enumValues<E>().firstOrNull { it.name == name } ?: default
