package com.retro99.reader.domain.pen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PenBoardTest {

    private fun stroke(id: String, page: Int = 1) =
        PenStroke(id, page, 0xFF000000, 0.005f, floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f), createdAt = id.hashCode().toLong())

    private fun PenBoard.ids(page: Int = 1) = strokes(page).map { it.id }

    /** What a store holding the board's ops ends up with. */
    private class FakeStore(initial: List<PenStroke> = emptyList()) {
        val rows = initial.associateBy { it.id }.toMutableMap()
        fun apply(ops: List<PenOp>) = ops.forEach { op ->
            when (op) {
                is PenOp.Insert -> rows[op.stroke.id] = op.stroke
                is PenOp.Delete -> op.ids.forEach { rows.remove(it) }
            }
        }
    }

    @Test
    fun `a new board has nothing to undo or redo`() {
        val board = PenBoard()
        assertFalse(board.canUndo)
        assertFalse(board.canRedo)
        assertTrue(board.undo().isEmpty())
        assertTrue(board.redo().isEmpty())
        assertTrue(board.strokes(1).isEmpty())
    }

    @Test
    fun `strokes are kept per page in drawing order`() {
        val board = PenBoard()
        board.add(stroke("a", 1))
        board.add(stroke("b", 2))
        board.add(stroke("c", 1))
        assertEquals(listOf("a", "c"), board.ids(1))
        assertEquals(listOf("b"), board.ids(2))
        assertEquals(mapOf(1 to 2, 2 to 1), board.pageCounts())
    }

    @Test
    fun `undo takes back the last stroke and redo puts the same ink back as a new stroke`() {
        val board = PenBoard()
        val a = stroke("a")
        board.add(a)
        board.add(stroke("b"))
        val undone = board.undo()
        assertEquals(listOf("a"), board.ids())
        assertEquals(listOf("b"), (undone.single() as PenOp.Delete).ids)
        assertTrue(board.canRedo)
        val redone = (board.redo().single() as PenOp.Insert).stroke
        assertEquals(listOf("a", redone.id), board.ids())
        assertNotEquals("b", redone.id, "a restore is a new stroke (see PenBoard)")
        assertEquals(stroke("b").createdAt, redone.createdAt)
        assertFalse(board.canRedo)
    }

    @Test
    fun `undoing an erase brings back exactly the erased strokes in their old order`() {
        val board = PenBoard()
        listOf("a", "b", "c", "d").forEach { board.add(stroke(it)) }
        board.erase(listOf("b", "c"))
        assertEquals(listOf("a", "d"), board.ids())
        board.undo()
        // New ids, same ink in the same order (told apart by drawing time, which a restore keeps).
        assertEquals(listOf("a", "b", "c", "d").map { stroke(it).createdAt }, board.strokes(1).map { it.createdAt })
        assertEquals("a", board.ids().first())
        assertEquals("d", board.ids().last())
        board.redo()
        assertEquals(listOf("a", "d"), board.ids())
    }

    @Test
    fun `undoing an erase restores the strokes under new ids because the erased ids may be deleted for good in Parrot Cloud`() {
        val board = PenBoard()
        listOf("a", "b", "c").forEach { board.add(stroke(it)) }
        board.erase(listOf("b"))

        val restored = board.undo().map { (it as PenOp.Insert).stroke }

        assertEquals(1, restored.size)
        assertNotEquals("b", restored.single().id)
        assertEquals(stroke("b").createdAt, restored.single().createdAt, "same ink, same drawing time")
        assertEquals(3, board.ids().size)
        assertEquals(listOf("a", "c"), board.ids().filterNot { it == restored.single().id }, "order kept: the restored stroke sits where b was")
        assertEquals(1, board.ids().indexOf(restored.single().id))
    }

    @Test
    fun `redo of an erase removes the restored strokes by their new ids and a second undo restores them again`() {
        val board = PenBoard()
        listOf("a", "b").forEach { board.add(stroke(it)) }
        board.erase(listOf("b"))
        val first = (board.undo().single() as PenOp.Insert).stroke

        val deleted = board.redo().single() as PenOp.Delete
        assertEquals(listOf(first.id), deleted.ids)
        assertEquals(listOf("a"), board.ids())

        val second = (board.undo().single() as PenOp.Insert).stroke
        assertNotEquals(first.id, second.id, "every restore is a new stroke")
        assertEquals(listOf("a", second.id), board.ids())
    }

    @Test
    fun `redoing a draw restores it under a new id and undo then takes that one away`() {
        val board = PenBoard()
        board.add(stroke("a"))
        board.undo()

        val redone = (board.redo().single() as PenOp.Insert).stroke

        assertNotEquals("a", redone.id)
        assertEquals(listOf(redone.id), board.ids())
        assertEquals(listOf(redone.id), (board.undo().single() as PenOp.Delete).ids)
        assertTrue(board.ids().isEmpty())
    }

    @Test
    fun `the store after undo and redo holds exactly the board's strokes whatever their ids`() {
        val store = FakeStore()
        val board = PenBoard()
        store.apply(board.add(stroke("a")))
        store.apply(board.add(stroke("b")))
        store.apply(board.erase(listOf("a", "b")))
        store.apply(board.undo())
        store.apply(board.undo())
        store.apply(board.redo())
        store.apply(board.undo())
        store.apply(board.redo())
        store.apply(board.redo())
        store.apply(board.undo())
        store.apply(board.undo())
        assertEquals(board.strokes(1).map { it.id }.toSet(), store.rows.keys)
    }

    @Test
    fun `a new stroke after an undo clears redo`() {
        val board = PenBoard()
        board.add(stroke("a"))
        board.undo()
        assertTrue(board.canRedo)
        board.add(stroke("b"))
        assertFalse(board.canRedo)
        assertTrue(board.redo().isEmpty())
        assertEquals(listOf("b"), board.ids())
    }

    @Test
    fun `erasing nothing records nothing`() {
        val board = PenBoard()
        board.add(stroke("a"))
        assertTrue(board.erase(listOf("missing")).isEmpty())
        assertTrue(board.erase(emptyList()).isEmpty())
        board.undo()
        assertFalse(board.canUndo)
        assertTrue(board.ids().isEmpty())
    }

    @Test
    fun `undo goes all the way back and no further`() {
        val board = PenBoard()
        repeat(50) { board.add(stroke("s$it")) }
        repeat(50) { assertTrue(board.undo().isNotEmpty()) }
        assertTrue(board.undo().isEmpty())
        assertTrue(board.ids().isEmpty())
        repeat(50) { assertTrue(board.redo().isNotEmpty()) }
        assertEquals(50, board.ids().size)
    }

    @Test
    fun `history is bounded and the oldest steps fall off while the ink stays`() {
        val board = PenBoard(maxHistory = 3)
        repeat(5) { board.add(stroke("s$it")) }
        repeat(10) { board.undo() }
        assertEquals(listOf("s0", "s1"), board.ids())
    }

    @Test
    fun `strokes loaded from the store are drawn but not undoable`() {
        val board = PenBoard(listOf(stroke("old")))
        assertEquals(listOf("old"), board.ids())
        assertFalse(board.canUndo)
        board.add(stroke("new"))
        board.undo()
        assertEquals(listOf("old"), board.ids())
    }

    @Test
    fun `the store after any mix of steps matches the board`() {
        val store = FakeStore()
        val board = PenBoard()
        fun step(ops: List<PenOp>) = store.apply(ops)
        step(board.add(stroke("a")))
        step(board.add(stroke("b")))
        step(board.add(stroke("c", page = 2)))
        step(board.erase(listOf("a")))
        step(board.undo())
        step(board.undo())
        step(board.redo())
        step(board.erase(listOf("c")))
        step(board.undo())
        assertEquals((board.strokes(1) + board.strokes(2)).map { it.id }.toSet(), store.rows.keys)
    }

    @Test
    fun `a board rebuilt from the store gives the same strokes`() {
        val store = FakeStore()
        val board = PenBoard()
        store.apply(board.add(stroke("a")))
        store.apply(board.add(stroke("b")))
        store.apply(board.erase(listOf("a")))
        val reopened = PenBoard(store.rows.values.sortedBy { it.createdAt })
        assertEquals(board.ids(), reopened.ids())
    }

    @Test
    fun `a page revision changes on every change of that page only`() {
        val board = PenBoard(listOf(stroke("old", 1)))
        val start = board.revision(1)
        board.add(stroke("a", 1))
        val afterAdd = board.revision(1)
        assertTrue(afterAdd != start)
        assertEquals(0, board.revision(2))
        board.add(stroke("b", 2))
        assertEquals(afterAdd, board.revision(1))
        board.erase(listOf("a"))
        val afterErase = board.revision(1)
        assertTrue(afterErase != afterAdd)
        board.undo()
        assertTrue(board.revision(1) != afterErase)
        board.erase(listOf("missing"))
        val steady = board.revision(1)
        board.erase(listOf("missing"))
        assertEquals(steady, board.revision(1))
    }

    @Test
    fun `undoing an erase of local-only ink restores it as local-only ink`() {
        val local = PenStroke("old", 1, 0xFF000000, 0.005f, floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f), createdAt = 1, localOnly = true)
        val board = PenBoard(listOf(local, stroke("own")), newId = { "new" })
        board.erase(listOf("old", "own"))

        val restored = board.undo().map { (it as PenOp.Insert).stroke }.associateBy { it.createdAt }

        assertTrue(restored.getValue(1).localOnly, "another account's ink must not upload under this one")
        assertFalse(restored.getValue("own".hashCode().toLong()).localOnly)
    }

    @Test
    fun `an erase then undo keeps a stroke local only after the store says another account took over`() {
        val a = stroke("a")
        val board = PenBoard(listOf(a), newId = { "new" })
        board.refreshFrom(listOf(PenStroke("a", 1, 0xFF000000, 0.005f, floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f), a.createdAt, localOnly = true)))
        board.erase(listOf("a"))
        val restored = (board.undo().single() as PenOp.Insert).stroke
        assertTrue(restored.localOnly)
    }

    @Test
    fun `strokes a sync pulled in appear on a board that stayed open and are not history`() {
        val board = PenBoard(listOf(stroke("a")))
        board.refreshFrom(listOf(stroke("a"), stroke("pulled")))
        assertEquals(setOf("a", "pulled"), board.ids().toSet())
        assertFalse(board.canUndo)
    }

    @Test
    fun `a refresh after an erase still marks the erased stroke local only for the undo`() {
        val a = stroke("a")
        val board = PenBoard(listOf(a), newId = { "new" })
        board.erase(listOf("a"))
        board.refreshFrom(listOf(PenStroke("a", 1, 0xFF000000, 0.005f, floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f), a.createdAt, localOnly = true)))
        assertEquals(emptyList(), board.ids())
        val restored = (board.undo().single() as PenOp.Insert).stroke
        assertTrue(restored.localOnly)
    }

    @Test
    fun `a stroke the store no longer holds leaves the board and is not history`() {
        val board = PenBoard(listOf(stroke("a"), stroke("b")))
        val seen = board.onBoardIds()
        board.refreshFrom(listOf(stroke("a")), seen)
        assertEquals(listOf("a"), board.ids())
        assertFalse(board.canUndo)
    }

    @Test
    fun `a stroke drawn while the store was being read is kept`() {
        val board = PenBoard(listOf(stroke("a")))
        val seen = board.onBoardIds()
        board.add(stroke("drawn-during-read"))
        board.refreshFrom(listOf(stroke("a")), seen)
        assertEquals(listOf("a", "drawn-during-read"), board.ids())
    }

    @Test
    fun `ink deleted elsewhere does not come back through undo and redo`() {
        val board = PenBoard(newId = { "new" })
        board.add(stroke("a"))
        board.refreshFrom(emptyList(), board.onBoardIds())
        assertFalse(board.canUndo)
        assertEquals(emptyList(), board.undo())
        assertEquals(emptyList(), board.redo())
        assertEquals(emptyList(), board.ids())
    }

    @Test
    fun `ink deleted elsewhere leaves undo but a stroke undone before it still redoes`() {
        val board = PenBoard(newId = { "new" })
        board.add(stroke("a"))
        board.add(stroke("b"))
        board.undo()
        board.refreshFrom(emptyList(), board.onBoardIds())
        assertEquals(emptyList(), board.undo())
        assertEquals(listOf("new"), board.redo().map { (it as PenOp.Insert).stroke.id })
        assertEquals(listOf("new"), board.ids())
    }

    @Test
    fun `an erase step keeps its other strokes when one was deleted elsewhere`() {
        var n = 0
        val board = PenBoard(listOf(stroke("a"), stroke("b")), newId = { "n-${n++}" })
        board.erase(listOf("a", "b"))
        board.undo()
        board.refreshFrom(listOf(stroke("n-0")), board.onBoardIds())
        assertEquals(listOf("n-0"), board.ids())
        assertEquals(listOf("n-0"), (board.redo().single() as PenOp.Delete).ids)
    }

    @Test
    fun `refreshFromRead takes the seen ids before the read`() = kotlinx.coroutines.test.runTest {
        val board = PenBoard(listOf(stroke("a")))
        board.refreshFromRead {
            board.add(stroke("drawn-during-read"))
            listOf(stroke("a"))
        }
        assertEquals(listOf("a", "drawn-during-read"), board.ids())
    }
}
