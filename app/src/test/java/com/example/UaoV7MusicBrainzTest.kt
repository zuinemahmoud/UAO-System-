package com.example.core.external

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.CloudConsentState
import com.example.core.metadata.AudioMetadataRecord
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7MusicBrainzTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v7_cloud_consent", Context.MODE_PRIVATE).edit().clear().commit()
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun musicBrainzEnforcesConsentUserAgentRateLimitAndSafeNonDestructiveMerge() = runBlocking {
        // 1. Blocked by consent initially
        val blocked = MusicBrainzClient.searchRecordings(
            context = context,
            title = "Atlas Signal",
            artist = "MFTH Studio",
            baseUrl = server.url("/ws/2").toString()
        )
        assertTrue(blocked.blockedByConsent)
        assertEquals(0, server.requestCount)

        // 2. Grant consent -> sends compliant User-Agent & parses MBID/ISRC
        AIProviderManager.setConsentState(context, CloudConsentState(allowMusicBrainzLookup = true))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "recordings": [
                    {
                      "id": "rec-mb-9999",
                      "score": 98,
                      "title": "Atlas Signal (Remastered)",
                      "isrcs": ["FR9X92600042"],
                      "artist-credit": [
                        { "name": "MFTH Studio", "artist": { "id": "art-mb-1111", "name": "MFTH Studio" } }
                      ],
                      "releases": [
                        {
                          "id": "rel-mb-2222",
                          "title": "Horizon V7",
                          "date": "2026-03-01",
                          "release-group": { "id": "rg-mb-3333" }
                        }
                      ]
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "id": "rel-mb-2222",
                  "title": "Horizon V7",
                  "date": "2026-03-01",
                  "barcode": "3616840001234",
                  "label-info": [
                    { "label": { "id": "lbl-mb-4444", "name": "MFTH Records" } }
                  ],
                  "artist-credit": [
                    { "name": "MFTH Studio", "artist": { "id": "art-mb-1111", "name": "MFTH Studio" } }
                  ]
                }
                """.trimIndent()
            )
        )

        val t0 = System.currentTimeMillis()
        val searchRes = MusicBrainzClient.searchRecordings(
            context = context,
            title = "Atlas Signal",
            artist = "MFTH Studio",
            minIntervalMs = 1000L,
            baseUrl = server.url("/ws/2").toString()
        )
        val relRes = MusicBrainzClient.lookupRelease(
            context = context,
            releaseMbid = "rel-mb-2222",
            minIntervalMs = 1000L,
            baseUrl = server.url("/ws/2").toString()
        )
        val elapsed = System.currentTimeMillis() - t0
        assertTrue("MusicBrainz rate limiter must space consecutive calls >= 1000ms (actual=${elapsed}ms)", elapsed >= 900L)

        assertTrue(searchRes.ok)
        assertTrue(relRes.ok)
        val req1 = server.takeRequest()
        assertEquals(MusicBrainzClient.USER_AGENT, req1.getHeader("User-Agent"))

        val mbMatch = searchRes.matches.first()
        assertEquals("rec-mb-9999", mbMatch.musicBrainzRecordingId)
        assertEquals("FR9X92600042", mbMatch.isrc)

        // 3. Safe non-destructive merge: existing confirmed title must NOT be overwritten
        val local = AudioMetadataRecord(
            title = "Atlas Signal [Studio Master]",
            artist = "MFTH Studio"
        )
        val plan = MetadataMergePlanner.planSafeMerge(local, mbMatch, overwriteConfirmedLocalFields = false)
        assertEquals("Atlas Signal [Studio Master]", plan.proposedRecord.title)
        assertEquals("Horizon V7", plan.proposedRecord.album)
        assertEquals("FR9X92600042", plan.proposedRecord.isrc)
        assertEquals("rec-mb-9999", plan.proposedRecord.musicBrainzRecordingId)
        assertTrue("title" in plan.skippedConfirmedFields)
    }

    @Test
    fun musicBrainzSearchesArtistsWorksLabelsAndHandles429OrMalformedJson() = runBlocking {
        AIProviderManager.setConsentState(context, CloudConsentState(allowMusicBrainzLookup = true))
        val baseUrl = server.url("/ws/2").toString()

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"artists":[{"id":"art-1","name":"MFTH Studio","score":95}]}"""))
        val art = MusicBrainzClient.searchArtists(context, "MFTH Studio", minIntervalMs = 0L, baseUrl = baseUrl)
        assertTrue(art.ok)
        assertEquals("art-1", art.matches.first().musicBrainzArtistId)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"works":[{"id":"wrk-1","title":"Atlas","iswcs":["T-012345678-9"],"score":90}]}"""))
        val wrk = MusicBrainzClient.searchWorks(context, "Atlas", minIntervalMs = 0L, baseUrl = baseUrl)
        assertTrue(wrk.ok)
        assertEquals("T-012345678-9", wrk.matches.first().iswc)
        assertEquals("wrk-1", wrk.matches.first().musicBrainzWorkId)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"labels":[{"id":"lbl-1","name":"MFTH Records","score":88}]}"""))
        val lbl = MusicBrainzClient.searchLabels(context, "MFTH Records", minIntervalMs = 0L, baseUrl = baseUrl)
        assertTrue(lbl.ok)
        assertEquals("lbl-1", lbl.matches.first().musicBrainzLabelId)

        server.enqueue(MockResponse().setResponseCode(429).setBody("Rate limited"))
        val rate = MusicBrainzClient.searchArtists(context, "MFTH", minIntervalMs = 0L, baseUrl = baseUrl)
        assertFalse(rate.ok)
        assertEquals(429, rate.httpCode)
        assertTrue(rate.diagnosticMessage.contains("429"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("<<<corrupt>>>"))
        val bad = MusicBrainzClient.searchRecordings(context, "Atlas", minIntervalMs = 0L, baseUrl = baseUrl)
        assertFalse(bad.ok)
        assertTrue(bad.diagnosticMessage.contains("Malformed JSON"))
    }
}
