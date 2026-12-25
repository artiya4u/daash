package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Test

class PlacesTest {
    @Test fun suggestions() {
        val got = Places.parseSuggestions("""{"suggestions":[
            {"placePrediction":{"placeId":"a1","structuredFormat":{"mainText":{"text":"Doi Inthanon"},"secondaryText":{"text":"Chom Thong, Chiang Mai"}},"distanceMeters":58200}},
            {"queryPrediction":{"text":{"text":"doi"}}},
            {"placePrediction":{"placeId":"b2","structuredFormat":{"mainText":{"text":"Doi Suthep"}}}}]}""")
        assertEquals(listOf(Places.Place("a1", "Doi Inthanon", "Chom Thong, Chiang Mai", 58200), Places.Place("b2", "Doi Suthep", "")), got)
        assertEquals("Doi Inthanon, Chom Thong, Chiang Mai", got[0].query); assertEquals("Doi Suthep", got[1].query)
        assertEquals(emptyList<Places.Place>(), Places.parseSuggestions("{}"))
    }

    @Test fun stationsNearestFirstAndOpenForBusiness() {
        val got = Places.parseStations("""{"places":[
            {"id":"far","displayName":{"text":"Shell"},"shortFormattedAddress":"Rama IV","location":{"latitude":2.0,"longitude":1.0},"businessStatus":"OPERATIONAL"},
            {"id":"shut","displayName":{"text":"Esso"},"location":{"latitude":0.5,"longitude":1.0},"businessStatus":"CLOSED_PERMANENTLY"},
            {"id":"near","displayName":{"text":"PTT"},"location":{"latitude":1.0}}]}""") { lat, lon -> (lat * 1000 + lon).toInt() }
        assertEquals(listOf("near", "far"), got.map { it.id }); assertEquals(listOf(1000, 2001), got.map { it.meters })
        assertEquals(emptyList<Places.Place>(), Places.parseStations("{}") { _, _ -> 0 })
    }

    @Test fun asksAgainOnlyIfBusy() {
        var calls = 0
        assertEquals("ok", Places.again(0) { if (++calls < 3) throw AppHttp.HttpError(429, "", true) else "ok" }); assertEquals(3, calls)
        calls = 0
        try { Places.again(0) { calls++; throw AppHttp.HttpError(403, "", false) } } catch (_: AppHttp.HttpError) {}
        assertEquals(1, calls); calls = 0
        try { Places.again(0) { calls++; throw AppHttp.HttpError(429, "", true) } } catch (_: AppHttp.HttpError) {}
        assertEquals(4, calls)
    }

    @Test fun keepsAnswersForAWhile() {
        var time = 0L
        val r = Recent<String, Int>(2, 1_000) { time }
        r["a"] = 1; r["b"] = 2
        assertEquals(1, r["a"])
        r["c"] = 3   // room for two: the one used longest ago goes
        assertEquals(listOf(1, null, 3), listOf(r["a"], r["b"], r["c"]))
        time = 999; assertEquals(1, r["a"])
        time = 1_000; assertEquals(null, r["a"])
        r["a"] = 4; assertEquals(4, r["a"])
    }

    @Test fun sameQuestion() {
        val asked = Places.askedAs("Khao Yai", 13.7461, 100.5342)
        assertEquals(asked, Places.askedAs("  khao   yai ", 13.7458, 100.5338))
        assertEquals(false, asked == Places.askedAs("khao yai", 13.80, 100.5342)); assertEquals(false, asked == Places.askedAs("khao ya", 13.7461, 100.5342)); assertEquals(false, asked == Places.askedAs("khao yai", null, null))
    }

    @Test fun positionIsRounded() { assertEquals(13.756, Places.round(13.7563309), 0.0) }
}
