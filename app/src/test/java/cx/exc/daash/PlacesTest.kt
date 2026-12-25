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

    @Test fun addressWithoutItsCode() {
        assertEquals("Chatuchak, Bangkok 10900, Thailand", PickPlaceActivity.withoutCode("RH4X+2C7, Chatuchak, Bangkok 10900, Thailand"))
        assertEquals("Chatuchak, Bangkok", PickPlaceActivity.withoutCode("RH4X+2C Chatuchak, Bangkok"))
        for (a in listOf("88 Sukhumvit 24, Bangkok", "C. de la Marina 19, Barcelona", "7+1 Cafe, Bangkok")) assertEquals(a, PickPlaceActivity.withoutCode(a))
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

    @Test fun positionIsRounded() { assertEquals(13.756, Places.round(13.7563309), 0.0) }
}
