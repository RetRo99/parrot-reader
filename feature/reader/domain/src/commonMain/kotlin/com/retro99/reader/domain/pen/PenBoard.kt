package com.retro99.reader.domain.pen

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** What must reach the store after a board change. */
sealed interface PenOp {
    class Insert(val stroke: PenStroke) : PenOp
    class Delete(val ids: List<String>) : PenOp
}

/**
 * The strokes of one book, by page, with undo and redo. Pure and single threaded: the screen owner
 * calls it, and applies the returned [PenOp]s to the store, so the store always matches the board.
 * Strokes loaded at the start are drawn but not part of the undo history.
 *
 * Every restore (undo of an erase, redo of a draw) is a new stroke with a new id ([newId]): the erased id may
 * already be deleted for good in Parrot Cloud, where a delete beats every upload of its id, and the board cannot
 * know whether the delete has reached it. A new id is right whether it has or not.
 */
@OptIn(ExperimentalUuidApi::class)
class PenBoard(
    initial: List<PenStroke> = emptyList(),
    private val maxHistory: Int = 200,
    private val newId: () -> String = { Uuid.random().toString() },
) {
    private sealed interface Step {
        class Added(var stroke: PenStroke) : Step
        class Erased(var strokes: List<PenStroke>) : Step
    }

    private fun Step.held(): List<PenStroke> = when (this) {
        is Step.Added -> listOf(stroke)
        is Step.Erased -> strokes
    }

    private val pages = HashMap<Int, ArrayList<PenStroke>>()
    private val revisions = HashMap<Int, Int>()

    /** The drawing order of every stroke ever on the board, so a restored stroke goes back where it was. */
    private val order = HashMap<String, Long>()
    private var nextOrder = 0L
    private val undoSteps = ArrayDeque<Step>()
    private val redoSteps = ArrayDeque<Step>()

    init {
        initial.forEach { insert(it) }
    }

    /** Changes with every insert or removal on [page]; lets a drawing cache know it is out of date. */
    fun revision(page: Int): Int = revisions[page] ?: 0

    val canUndo: Boolean get() = undoSteps.isNotEmpty()
    val canRedo: Boolean get() = redoSteps.isNotEmpty()

    /** The page's strokes in drawing order. The list is the board's own: read it, do not keep it. */
    fun strokes(page: Int): List<PenStroke> = pages[page] ?: emptyList()

    /**
     * Takes in what the store holds now, for a board that stayed open while another account signed in or a sync pulled:
     * strokes the board knows get the store's local-only flag (so an erase then undo restores them as the store has them),
     * strokes it never saw are added. Not history.
     * A stroke the store no longer holds is dropped (erased on another device, QA-BUG-2216), but only one in [seenBefore]: the ids
     * [onBoardIds] gave before the store was read, so a stroke drawn while the read ran is never taken for deleted. [stored] must
     * include strokes still waiting to be written (PenStrokeRepository.load does).
     */
    fun refreshFrom(stored: List<PenStroke>, seenBefore: Set<String> = emptySet()) {
        val storedIds = stored.mapTo(HashSet()) { it.id }
        val gone = removeAll(pages.values.flatten().filter { it.id in seenBefore && it.id !in storedIds }.map { it.id }).mapTo(HashSet()) { it.id }
        // Ink deleted elsewhere must not come back through undo or redo (a restore would upload it under a new id).
        if (gone.isNotEmpty()) {
            forget(undoSteps, gone)
            forget(redoSteps, gone)
        }
        // Strokes held by undo and redo steps (erased or undone ones) are off the board but come back from the store's state.
        val onBoard = (pages.values.flatten() + (undoSteps + redoSteps).flatMap { it.held() }).associateBy { it.id }
        for (s in stored) {
            val known = onBoard[s.id]
            when {
                known != null -> known.localOnly = s.localOnly
                s.id !in order -> insert(s)
            }
        }
    }

    private fun forget(steps: ArrayDeque<Step>, ids: Set<String>) {
        val kept = steps.mapNotNull { step ->
            when (step) {
                is Step.Added -> step.takeIf { it.stroke.id !in ids }
                is Step.Erased -> step.strokes.filter { it.id !in ids }.takeIf { it.isNotEmpty() }?.let { step.strokes = it; step }
            }
        }
        steps.clear()
        steps.addAll(kept)
    }

    /** Reads the store with [read] and refreshes from it; the ids are taken before the read, so ink drawn during it is never dropped. */
    suspend fun refreshFromRead(read: suspend () -> List<PenStroke>) {
        val seen = onBoardIds()
        refreshFrom(read(), seen)
    }

    /** The ids of the strokes drawn now; taken before reading the store for [refreshFrom]. */
    fun onBoardIds(): Set<String> = pages.values.flatMapTo(HashSet()) { list -> list.map { it.id } }

    /** Page -> number of strokes, for pages that have ink. */
    fun pageCounts(): Map<Int, Int> = pages.filterValues { it.isNotEmpty() }.mapValues { it.value.size }

    fun add(stroke: PenStroke): List<PenOp> {
        insert(stroke)
        record(Step.Added(stroke))
        redoSteps.clear()
        return listOf(PenOp.Insert(stroke))
    }

    /** Removes the strokes with [ids] (unknown ids are ignored); nothing removed, no ops, no history. */
    fun erase(ids: Collection<String>): List<PenOp> {
        val removed = removeAll(ids)
        if (removed.isEmpty()) return emptyList()
        record(Step.Erased(removed))
        redoSteps.clear()
        return listOf(PenOp.Delete(removed.map { it.id }))
    }

    fun undo(): List<PenOp> {
        val step = undoSteps.removeLastOrNull() ?: return emptyList()
        redoSteps.addLast(step)
        return reverse(step)
    }

    fun redo(): List<PenOp> {
        val step = redoSteps.removeLastOrNull() ?: return emptyList()
        undoSteps.addLast(step)
        return reverse(step, forward = true)
    }

    /** Undo applies a step's opposite; redo ([forward]) applies the step itself. */
    private fun reverse(step: Step, forward: Boolean = false): List<PenOp> = when (step) {
        is Step.Added ->
            if (forward) restore(listOf(step.stroke)).also { step.stroke = it.single() }.toInserts()
            else removeAll(listOf(step.stroke.id)).toDelete()
        is Step.Erased ->
            if (forward) removeAll(step.strokes.map { it.id }).toDelete()
            else restore(step.strokes).also { step.strokes = it }.toInserts()
    }

    /** Puts [strokes] back as new strokes (same ink, place and drawing time, new ids); the step then names the new ids. */
    private fun restore(strokes: List<PenStroke>): List<PenStroke> = strokes.map { old ->
        val fresh = PenStroke(newId(), old.page, old.color, old.width, old.points, old.createdAt, old.localOnly)
        order[fresh.id] = order.getValue(old.id)
        insert(fresh)
        fresh
    }

    private fun List<PenStroke>.toInserts(): List<PenOp> = map { PenOp.Insert(it) }

    private fun List<PenStroke>.toDelete(): List<PenOp> = if (isEmpty()) emptyList() else listOf(PenOp.Delete(map { it.id }))

    private fun record(step: Step) {
        undoSteps.addLast(step)
        while (undoSteps.size > maxHistory) undoSteps.removeFirst()
    }

    private fun insert(stroke: PenStroke) {
        val seq = order.getOrPut(stroke.id) { nextOrder++ }
        val list = pages.getOrPut(stroke.page) { ArrayList() }
        // Drawing order is mostly append; a restored stroke is found by its old place.
        var at = list.size
        while (at > 0 && order.getValue(list[at - 1].id) > seq) at--
        list.add(at, stroke)
        revisions[stroke.page] = (revisions[stroke.page] ?: 0) + 1
    }

    private fun removeAll(ids: Collection<String>): List<PenStroke> {
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toHashSet()
        val removed = ArrayList<PenStroke>()
        for (list in pages.values) {
            if (list.none { it.id in wanted }) continue
            val keep = ArrayList<PenStroke>(list.size)
            val before = removed.size
            for (stroke in list) if (stroke.id in wanted) removed += stroke else keep += stroke
            removed.getOrNull(before)?.let { revisions[it.page] = (revisions[it.page] ?: 0) + 1 }
            list.clear()
            list.addAll(keep)
        }
        return removed
    }
}
