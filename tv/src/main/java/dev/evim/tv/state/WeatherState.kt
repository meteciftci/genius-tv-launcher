package dev.evim.tv.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.evim.tv.data.City
import dev.evim.tv.data.DemoMode
import dev.evim.tv.data.Forecast
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.Weather
import dev.evim.tv.data.WeatherClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class WeatherState(
    private val scope: CoroutineScope,
    private val prefs: LauncherPrefs,
) {
    var forecast by mutableStateOf<Forecast?>(null)
        private set
    val weather: Weather? get() = forecast?.current
    var city by mutableStateOf(prefs.city)
        private set
    var citySearchResults by mutableStateOf<List<City>>(emptyList())
        private set
    var citySearching by mutableStateOf(false)
        private set
    private var weatherJob: Job? = null
    private var searchJob: Job? = null

    fun useDemoCity() {
        city = DemoMode.CITY
        forecast = null
        startWeatherUpdates()
    }

    fun selectCity(selected: City) {
        prefs.city = selected
        city = selected
        forecast = null
        startWeatherUpdates()
    }

    /** Kumandayla yazarken her harfte istek atmamak için kısa bir bekleme ile arar. */
    fun searchCity(query: String) {
        searchJob?.cancel()
        if (query.trim().length < 2) {
            citySearchResults = emptyList()
            citySearching = false
            return
        }
        searchJob = scope.launch {
            delay(400)
            citySearching = true
            citySearchResults = runCatching { withContext(Dispatchers.IO) { WeatherClient.searchCities(query) } }
                .getOrDefault(emptyList())
            citySearching = false
        }
    }

    fun startWeatherUpdates() {
        weatherJob?.cancel()
        weatherJob = scope.launch {
            while (true) {
                forecast = runCatching { withContext(Dispatchers.IO) { WeatherClient.fetch(city) } }
                    .getOrDefault(forecast)
                delay(WEATHER_REFRESH_MS)
            }
        }
    }

    fun refreshFromPreferences() {
        val restoredCity = prefs.city
        if (city != restoredCity) {
            city = restoredCity
            forecast = null
            startWeatherUpdates()
        }
    }

    private companion object {
        const val WEATHER_REFRESH_MS = 30 * 60 * 1000L
    }
}
