package com.retro99.catalogue.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class AcquisitionLimitsTest {
    @Test
    fun `audio has the FAT32-maximum limit (4 GiB minus 1) and every other file the 512 MiB one`() {
        assertEquals((4L shl 30) - 1, CatalogueAcquisitionLimits.maxFileBytesFor("audio/mpeg"))
        assertEquals(512L * 1024 * 1024, CatalogueAcquisitionLimits.maxFileBytesFor("application/epub+zip"))
        assertEquals(512L * 1024 * 1024, CatalogueAcquisitionLimits.maxFileBytesFor(""))
    }
}
