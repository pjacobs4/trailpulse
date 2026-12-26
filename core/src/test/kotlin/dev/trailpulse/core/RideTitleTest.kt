package dev.trailpulse.core

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class RideTitleTest {
    @Test fun `automatic titles use the local start date including before midnight and without a bike`() {
        val start=Instant.parse("2026-11-02T07:59:00Z").toEpochMilli()
        val zone=ZoneId.of("America/Los_Angeles")
        assertEquals("YT Decoy ride · 2026-11-01",defaultRideTitle("YT Decoy",start,zone))
        assertEquals("Bike ride · 2026-11-01",defaultRideTitle(null,start,zone))
        assertEquals("YT Decoy ride · 2026-11-02",defaultRideTitle("YT Decoy",start+120_000,zone))
    }
}
