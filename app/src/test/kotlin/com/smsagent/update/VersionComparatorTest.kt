package com.smsagent.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {

    @Test
    fun comparesSemanticVersionsNumerically() {
        assertTrue(VersionComparator.isNewer("1.3.20", "1.3.21"))
        assertTrue(VersionComparator.isNewer("1.9.9", "1.10.0"))
        assertTrue(VersionComparator.isNewer("v1.3.20", "v2.0.0"))
        assertTrue(VersionComparator.isNewer("1.3", "1.3.1"))
    }

    @Test
    fun handlesEqualAndOlderVersions() {
        assertFalse(VersionComparator.isNewer("1.3.20", "1.3.20"))
        assertFalse(VersionComparator.isNewer("v1.3.20", "1.3.20"))
        assertFalse(VersionComparator.isNewer("1.3.20", "1.3.19"))
        assertFalse(VersionComparator.isNewer("2.0.0", "1.99.99"))
    }

    @Test
    fun stripsPreReleaseAndBuildMetadata() {
        assertEquals("1.3.21", VersionComparator.normalize("v1.3.21-beta.1+42"))
        assertFalse(VersionComparator.isNewer("1.3.21", "v1.3.21-rc1"))
        assertTrue(VersionComparator.isNewer("1.3.20-alpha", "1.3.21+build"))
    }

    @Test
    fun handlesBlankAndDevVersions() {
        assertTrue(VersionComparator.isNewer("dev", "v1.3.21"))
        assertFalse(VersionComparator.isNewer("1.3.20", ""))
        assertFalse(VersionComparator.isNewer("dev", "dev"))
    }
}
