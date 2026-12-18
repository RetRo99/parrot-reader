package com.retro99.reader.domain.pen

enum class GestureState { Idle, Drawing, Erasing, Ignoring }

enum class GestureOutcome { Commit, Discard }

/** The state of the touch in hand on the pen layer; the points themselves stay with the caller. */
class PenGesture {
    var state = GestureState.Idle
        private set
    var page = 0
        private set

    /** True when the touch is the pen layer's: the caller then keeps it. */
    fun down(action: PenAction, page: Int?, boardReady: Boolean): Boolean {
        if (action == PenAction.PassThrough) return false
        if (!boardReady || page == null) {
            state = GestureState.Ignoring
            return true
        }
        this.page = page
        state = if (action == PenAction.Erase) GestureState.Erasing else GestureState.Drawing
        return true
    }

    /** The finger or stylus lifted: [points] drawn, [erased] strokes touched. The rest of the touch is nobody's. */
    fun up(points: Int, erased: Int): GestureOutcome {
        val commit = (state == GestureState.Drawing && points > 0) || (state == GestureState.Erasing && erased > 0)
        if (state != GestureState.Idle) state = GestureState.Ignoring
        return if (commit) GestureOutcome.Commit else GestureOutcome.Discard
    }

    /** The system took the touch away: a real stroke (two points or more) is ink the user saw drawn, so it is kept; an erase is not applied. */
    fun cancel(points: Int): GestureOutcome {
        val commit = state == GestureState.Drawing && points >= 2
        state = GestureState.Idle
        return if (commit) GestureOutcome.Commit else GestureOutcome.Discard
    }

    fun reset() {
        state = GestureState.Idle
    }
}
