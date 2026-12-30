package com.example

import com.example.network.FootballDataCsvParser
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OmegaCsvImportTest {

    @Test
    fun testFootballDataCsvClassifiesWithoutInventingKickoffTime() {
        val csv = """
            Div,Date,Time,HomeTeam,AwayTeam,FTHG,FTAG,HTHG,HTAG,HC,AC,HY,AY
            E0,28/12/2026,15:00,Arsenal,Chelsea,2,1,1,0,6,4,2,3
            E0,27/12/2026,,Liverpool,Everton,3,0,2,0,8,2,1,2
            E0,BADDATE,,Broken,Row,1,1,,,,,,
        """.trimIndent()

        val summary = FootballDataCsvParser.parseCsv(csv, "FD_TEST")
        assertEquals(3, summary.totalRowsSeen)
        assertEquals(2, summary.validMatches.size)
        assertEquals(1, summary.rejectedRows)
        assertEquals(1, summary.trainingEligibleCount)
        assertEquals(1, summary.statisticallyUsableCount)

        val withTime = summary.validMatches[0]
        assertEquals(FootballDataCsvParser.STATUS_TRAINING_ELIGIBLE, withTime.chronologyStatus)
        assertEquals("15:00", withTime.kickoffTime)
        assertEquals(6, withTime.cornersHome)

        val withoutTime = summary.validMatches[1]
        assertEquals(FootballDataCsvParser.STATUS_STATISTICALLY_USABLE, withoutTime.chronologyStatus)
        assertNull("Missing kickoff time must remain null", withoutTime.kickoffTime)
    }

    @Test
    fun testZipImportComputesSha256AndParsesEntries() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            zos.putNextEntry(ZipEntry("E0.csv"))
            val csv = "Date,HomeTeam,AwayTeam,FTHG,FTAG\n2026-10-01,TeamA,TeamB,1,0\n"
            zos.write(csv.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val summary = FootballDataCsvParser.parseZipStream(ByteArrayInputStream(bos.toByteArray()), "wfd_test.zip")
        assertEquals(1, summary.validMatches.size)
        assertNotNull(summary.sha256Hex)
        assertEquals(64, summary.sha256Hex?.length)
    }
}
