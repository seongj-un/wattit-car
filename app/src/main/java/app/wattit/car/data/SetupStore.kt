package app.wattit.car.data

import android.content.Context

/** Where the car usually charges and how; the settings screen changes these. */
data class ChargingSetup(
    /** `home` or `public`. */
    val place: String = "home",
    /** Public charging: `member`, `roaming` or `nonmember`; null until the driver says. */
    val payment: String? = null,
    /** Public charging: `slow` or `fast`. */
    val chargerSpeed: String? = null,
    /** The usual target (%), sent as `soc_target`. */
    val socTarget: Int = 80,
    /** Home charger output (kW). */
    val chargerKw: Double = 7.0,
    /** Home tariff: `self_low` (low voltage) or `self_high` (high voltage). */
    val mode: String = "self_low",
)

interface SetupStore {
    fun load(): ChargingSetup
    fun save(setup: ChargingSetup)
}

/** In memory, for tests and previews. */
class MemorySetupStore(private var setup: ChargingSetup = ChargingSetup()) : SetupStore {
    override fun load() = setup
    override fun save(setup: ChargingSetup) {
        this.setup = setup
    }
}

/** SharedPreferences; holds no personal data (no location, no times). */
class PrefsSetupStore(context: Context) : SetupStore {
    private val prefs = context.applicationContext.getSharedPreferences("charging_setup", Context.MODE_PRIVATE)

    override fun load(): ChargingSetup {
        val defaults = ChargingSetup()
        return ChargingSetup(
            place = prefs.getString("place", defaults.place)?.takeIf { it in PLACES } ?: defaults.place,
            payment = prefs.getString("payment", null)?.takeIf { it in PAYMENTS },
            chargerSpeed = prefs.getString("charger_speed", null)?.takeIf { it in SPEEDS },
            socTarget = prefs.getInt("soc_target", defaults.socTarget).takeIf { it in 50..100 } ?: defaults.socTarget,
            chargerKw = prefs.getFloat("charger_kw", defaults.chargerKw.toFloat()).toDouble().takeIf { it > 0 && it <= 1000 } ?: defaults.chargerKw,
            mode = prefs.getString("mode", defaults.mode)?.takeIf { it in MODES } ?: defaults.mode,
        )
    }

    override fun save(setup: ChargingSetup) {
        prefs.edit()
            .putString("place", setup.place)
            .putString("payment", setup.payment)
            .putString("charger_speed", setup.chargerSpeed)
            .putInt("soc_target", setup.socTarget)
            .putFloat("charger_kw", setup.chargerKw.toFloat())
            .putString("mode", setup.mode)
            .apply()
    }

    private companion object {
        val PLACES = setOf("home", "public")
        val PAYMENTS = setOf("member", "roaming", "nonmember")
        val SPEEDS = setOf("slow", "fast")
        val MODES = setOf("self_low", "self_high")
    }
}
