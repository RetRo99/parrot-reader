package com.retro99.reader.ui.navigator

// shortcut: shared code in this package calls putIfAbsent, which Kotlin's library has on Android and
// iPhone but not in the browser. Two call sites; replacing them with getOrPut removes this.
fun <K, V> MutableMap<K, V>.putIfAbsent(key: K, value: V): V? = this[key] ?: run { put(key, value); null }
