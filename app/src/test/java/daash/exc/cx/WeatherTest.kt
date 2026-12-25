package daash.exc.cx

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherTest {
    private fun forecast(mm: String, probability: String) =
        JSONObject("""{"minutely_15":{"precipitation":[$mm]},"hourly":{"precipitation_probability":[$probability]}}""")

    @Test fun rainStartsAtTheFirstWetQuarter() {
        assertEquals(2, Weather.firstRainSlot(forecast("0,0.1,0.2,1.4", "90,90,90")))
        assertEquals(4, Weather.firstRainSlot(forecast("0,0,0,0", "10,60,80")))
        assertNull(Weather.firstRainSlot(forecast("0,0.1", "10,59,0")))
        assertNull(Weather.firstRainSlot(JSONObject("{}")))
    }
}
