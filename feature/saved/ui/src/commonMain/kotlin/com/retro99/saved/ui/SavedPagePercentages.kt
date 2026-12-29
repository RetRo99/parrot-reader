package com.retro99.saved.ui

import com.retro99.saved.domain.model.SavedItem
import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Device-local measurements. An anchor remains the source of truth for navigation and sync. */
class SavedPagePercentages {
    private var size: Pair<Int, Int>? = null
    private var settings: Any? = null
    private var waitingForLayout = false
    private var readerClosing = false
    var generation: Long = 0
        private set
    private val values = MutableStateFlow<Map<String, Pair<Any, Double>>>(emptyMap())
    val changes = values.asStateFlow()

    fun window(width: Int, height: Int) {
        val next = width to height
        if (size != next) {
            Logger.d(tag = "SavedPagePercent") { "window $size -> $next" }
            size = next
            invalidate()
        }
    }

    fun settings(value: Any) {
        if (settings != value) {
            val hadSettings = settings != null
            settings = value
            if (hadSettings) {
                Logger.d(tag = "SavedPagePercent") { "settings changed" }
                reflow()
            }
        }
    }

    fun invalidate() {
        generation++
        Logger.d(tag = "SavedPagePercent") { "invalidate generation=$generation" }
        values.value = emptyMap()
    }

    fun readerOpened() {
        readerClosing = false
        invalidate()
    }
    fun readerClosed() { readerClosing = true }
    fun viewportChanged() { if (!readerClosing) reflow() }

    fun reflow() {
        waitingForLayout = true
        invalidate()
    }

    fun settled(measuredGeneration: Long) {
        Logger.d(tag = "SavedPagePercent") { "settle expected=$measuredGeneration current=$generation" }
        if (generation == measuredGeneration) waitingForLayout = false
    }

    fun record(id: String, anchor: Any, progression: Double, measuredGeneration: Long) {
        Logger.d(tag = "SavedPagePercent") { "record generation=$measuredGeneration current=$generation waiting=$waitingForLayout progression=$progression" }
        if (!readerClosing && !waitingForLayout && generation == measuredGeneration && progression.isFinite() && progression in 0.0..1.0) {
            values.value = values.value + (id to (anchor to progression))
        }
    }

    fun get(id: String, anchor: Any): Double? = values.value[id]?.takeIf { it.first == anchor }?.second
    fun get(item: SavedItem): Double? = get(item.id, item.pageMeasurementKey())
    fun matchesWindow(width: Int, height: Int): Boolean = size == (width to height)
}

fun SavedItem.pageMeasurementKey(): Any = Triple(book.key, location, anchor)

val savedPagePercentages = SavedPagePercentages()
