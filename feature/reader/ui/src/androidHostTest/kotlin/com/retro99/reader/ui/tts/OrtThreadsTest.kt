package com.retro99.reader.ui.tts

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Threads for the ONNX voices by big-core layout (run readaloud-kokoro-speed bench, NOTES.md). */
class OrtThreadsTest {
    @Test fun `Fold 3 and Lenovo, one prime and three big cores, use four threads`() {
        assertEquals(4, intraOpThreads(listOf(325, 325, 325, 325, 828, 828, 828, 1024)))
        assertEquals(4, intraOpThreads(listOf(313, 313, 313, 313, 777, 777, 777, 1024)))
    }

    @Test fun `S24, six big cores of three kinds, stays at four`() {
        assertEquals(4, intraOpThreads(listOf(253, 253, 253, 253, 653, 653, 653, 730, 730, 1024)))
    }

    @Test fun `two big and six little cores use two threads, none waits on a little core`() {
        assertEquals(2, intraOpThreads(listOf(380, 380, 380, 380, 380, 380, 1024, 1024)))
    }

    @Test fun `equal cores use up to four`() {
        assertEquals(4, intraOpThreads(List(8) { 1024 }))
        assertEquals(2, intraOpThreads(List(2) { 1024 }))
    }

    @Test fun `a single big core still gets two threads`() {
        assertEquals(2, intraOpThreads(listOf(400, 400, 400, 1024)))
    }

    @Test fun `unknown capacities fall back to the processor count`() {
        assertEquals(4, intraOpThreads(List(8) { 0 }))
        assertEquals(4, intraOpThreads(emptyList(), processors = 6))
    }

    // sysfs layouts: cpu number to (cpu_capacity, cpuinfo_max_freq), null when the file is missing

    @Test fun `sparse cpu numbers still count every big core`() {
        val root = cpus(
            0 to (400 to 1_800_000), 1 to (400 to 1_800_000), 2 to (400 to 1_800_000), 3 to (400 to 1_800_000),
            8 to (1024 to 2_800_000), 9 to (1024 to 2_800_000), 10 to (1024 to 2_800_000),
        )
        assertEquals(OrtThreads(3, "cpu_capacity", 7), ortThreads(root, processors = 8))
    }

    @Test fun `one core without cpu_capacity uses max_freq for every core`() {
        val root = cpus(
            0 to (325 to 1_804_800), 1 to (325 to 1_804_800), 2 to (325 to 1_804_800), 3 to (325 to 1_804_800),
            4 to (828 to 2_419_200), 5 to (828 to 2_419_200), 6 to (828 to 2_419_200), 7 to (null to 2_841_600),
        )
        assertEquals(OrtThreads(4, "cpuinfo_max_freq", 8), ortThreads(root, processors = 8))
    }

    @Test fun `nothing readable falls back to the processor count`() {
        val root = cpus(0 to (null to null), 1 to (null to null))
        assertEquals(OrtThreads(3, "processors", 3), ortThreads(root, processors = 3))
        assertEquals(OrtThreads(4, "processors", 6), ortThreads(tempDir(), processors = 6))
    }

    @Test fun `fewer online cpus than big cores caps the threads`() {
        val root = cpus(
            0 to (400 to null), 1 to (400 to null),
            2 to (1024 to null), 3 to (1024 to null), 4 to (1024 to null), 5 to (1024 to null), 6 to (1024 to null), 7 to (1024 to null),
        )
        assertEquals(OrtThreads(3, "cpu_capacity", 8), ortThreads(root, processors = 3))
    }

    @Test fun `one prime, three big and four little cores give four`() {
        val root = cpus(*(0..3).map { it to (325 to null) }.toTypedArray(), *(4..6).map { it to (828 to null) }.toTypedArray(), 7 to (1024 to null))
        assertEquals(OrtThreads(4, "cpu_capacity", 8), ortThreads(root, processors = 8))
    }

    @Test fun `two big and six little cores give two`() {
        val root = cpus(*(0..5).map { it to (380 to null) }.toTypedArray(), 6 to (1024 to null), 7 to (1024 to null))
        assertEquals(OrtThreads(2, "cpu_capacity", 8), ortThreads(root, processors = 8))
    }

    @Test fun `frequency only with unequal clusters counts cores at half the fastest or more`() {
        val root = cpus(
            *(0..3).map { it to (null to 1_000_000) }.toTypedArray(),
            *(4..6).map { it to (null to 2_000_000) }.toTypedArray(),
            7 to (null to 3_000_000),
        )
        assertEquals(OrtThreads(4, "cpuinfo_max_freq", 8), ortThreads(root, processors = 8))
        val twoBig = cpus(*(0..5).map { it to (null to 1_400_000) }.toTypedArray(), 6 to (null to 3_000_000), 7 to (null to 3_000_000))
        assertEquals(OrtThreads(2, "cpuinfo_max_freq", 8), ortThreads(twoBig, processors = 8))
    }

    private fun tempDir(): File = Files.createTempDirectory("ort-threads").toFile().apply { deleteOnExit() }

    private fun cpus(vararg cores: Pair<Int, Pair<Int?, Int?>>): File = tempDir().also { root ->
        File(root, "cpufreq").mkdirs() // not a cpuN directory, must be ignored
        File(root, "cpuidle").mkdirs()
        for ((n, values) in cores) {
            val dir = File(root, "cpu$n").apply { mkdirs() }
            values.first?.let { File(dir, "cpu_capacity").writeText("$it\n") }
            values.second?.let { File(dir, "cpufreq").mkdirs(); File(dir, "cpufreq/cpuinfo_max_freq").writeText("$it\n") }
        }
    }
}
