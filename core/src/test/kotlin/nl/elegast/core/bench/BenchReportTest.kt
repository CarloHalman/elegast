package nl.elegast.core.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchReportTest {
    @Test
    fun jsonEscapesTextAndKeepsNumbers() {
        val text = Json.write(mapOf("a" to "x\"y\\z\n", "n" to 3, "d" to 1.5, "whole" to 2.0, "ok" to true, "none" to null))
        assertTrue(text, text.contains("\"a\": \"x\\\"y\\\\z\\n\""))
        assertTrue(text.contains("\"n\": 3"))
        assertTrue(text.contains("\"d\": 1.5"))
        assertTrue(text.contains("\"whole\": 2"))
        assertTrue(text.contains("\"ok\": true"))
        assertTrue(text.contains("\"none\": null"))
    }

    @Test
    fun aNumberThatIsNotFiniteIsNull() {
        assertEquals("[\n  null,\n  null\n]", Json.write(listOf(Double.NaN, Float.POSITIVE_INFINITY)))
    }

    @Test
    fun emptyListsAndMapsStayShort() {
        assertEquals("{\n  \"a\": [],\n  \"b\": {}\n}", Json.write(mapOf("a" to emptyList<Int>(), "b" to emptyMap<String, Int>())))
    }

    private val tuning = BenchTuning(0.3f, 450, 60, 450, true)

    @Test
    fun theExportHoldsTheRecordsAndTheRereads() {
        val record = BenchRecord(1L, "note", "m", 12.5, 800, 2100, 2500, 0.168, 4, 900.0, 850.0, 31.5f, 1, tuning.label)
        val reread = RereadReport(2L, "n1", 30.0, "m", 4, 700, listOf(Reread.summarize(3, listOf(300L, 400L))), 950.0, 30f, 33f, tuning.label)
        val json = BenchReport.toJson(5L, mapOf("model" to "Phone"), tuning, listOf(record), listOf(reread))
        assertTrue(json.endsWith("}\n"))
        for (part in listOf("\"model\": \"Phone\"", "\"vadThreshold\": 0.3", "\"kind\": \"note\"", "\"decodeMs\": 2100", "\"windowSeconds\": 3", "\"keepsUp\": true", "\"batteryTempAfterC\": 33")) {
            assertTrue("missing $part in $json", json.contains(part))
        }
    }

    @Test
    fun aMissingMeasurementIsNullNotZero() {
        val record = BenchRecord(1L, "piece", "m", 1.0, 0, 100, 120, 0.1, 4, null, null, null, null, tuning.label)
        val json = BenchReport.toJson(5L, emptyMap(), tuning, listOf(record), emptyList())
        assertTrue(json.contains("\"peakMemoryMb\": null"))
        assertTrue(json.contains("\"batteryTempC\": null"))
    }

    @Test
    fun theSpeechModelReadsWithFourThreadsUnlessTheBenchSaysOtherwise() {
        assertEquals(4, nl.elegast.core.internal.Tuning.speechThreads)
        assertEquals(4, tuning.speechThreads)
    }

    @Test
    fun theLabelNamesTheSettings() {
        assertEquals("thr0.30 pre450 on60 hang450 gain", tuning.label)
        assertEquals("thr0.50 pre0 on32 hang500 nogain", BenchTuning(0.5f, 0, 32, 500, false).label)
    }

    @Test
    fun memoryIsReadFromTheStatusText() {
        val status = "Name:\tapp\nVmPeak:\t 2000000 kB\nVmHWM:\t  123456 kB\nVmRSS:\t  100000 kB\n"
        assertEquals(123456L, SystemStats.statusKb(status, "VmHWM"))
        assertEquals(100000L, SystemStats.statusKb(status, "VmRSS"))
        assertEquals(null, SystemStats.statusKb(status, "VmSwap"))
    }

    @Test
    fun theLiveRereadsOfRealRecordingsAreSummarisedInTheExport() {
        fun live(wallMs: Long) = BenchRecord(1L, "live", "m", 4.0, 0, wallMs - 50, wallMs, 0.2, 4, null, null, null, null, tuning.label)
        val records = listOf(live(400), live(500), live(600), BenchRecord(1L, "piece", "m", 2.0, 0, 100, 120, 0.1, 4, null, null, null, null, tuning.label))
        val stat = Reread.summarizeLive(records)!!
        assertEquals(3, stat.points)
        assertEquals(4, stat.windowSeconds)
        assertTrue(stat.keepsUp)
        assertEquals(null, Reread.summarizeLive(records.takeLast(1)))
        val json = BenchReport.toJson(5L, emptyMap(), tuning, records, emptyList())
        assertTrue(json, json.contains("\"liveWords\": {"))
        assertTrue(json.contains("\"points\": 3"))
    }
}
