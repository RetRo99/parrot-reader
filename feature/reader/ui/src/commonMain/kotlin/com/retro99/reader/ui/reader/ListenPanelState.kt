package com.retro99.reader.ui.reader

/** Session navigation, retained with ReaderViewModel across configuration changes. */
enum class ListenPanelState {
    Closed, Listen, Voice;

    fun open() = Listen
    fun voice() = Voice
    fun back() = if (this == Voice) Listen else Closed
    fun close() = Closed

    /** Share of the reader's height the panel takes. */
    val heightFraction: Float get() = if (this == Voice) 0.92f else 0.5f
}
