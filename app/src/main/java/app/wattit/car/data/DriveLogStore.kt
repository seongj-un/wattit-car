package app.wattit.car.data

import android.content.Context

/**
 * What the app keeps between ignition cycles for the departure log and saving confirmation. Departure times
 * and the pending saving stay on the device only; nothing here is logged.
 */
interface DriveLogStore {
    /** KST date (YYYY-MM-DD) whose first P release was already taken. */
    var lastDepartureDay: String?

    /** Departures not sent yet (ISO times, oldest first). */
    var pendingDepartures: List<String>

    /** The saving the driver last heard, to confirm once the car is seen charged. */
    var pendingSavingId: String?

    /** Battery (%) when the car was last put in P. */
    var parkedSoc: Int?
}

class MemoryDriveLogStore : DriveLogStore {
    override var lastDepartureDay: String? = null
    override var pendingDepartures: List<String> = emptyList()
    override var pendingSavingId: String? = null
    override var parkedSoc: Int? = null
}

/** SharedPreferences, excluded from backup with the rest of the app's data (allowBackup is off). */
class PrefsDriveLogStore(context: Context) : DriveLogStore {
    private val prefs = context.applicationContext.getSharedPreferences("drive_log", Context.MODE_PRIVATE)

    override var lastDepartureDay: String?
        get() = prefs.getString(LAST_DAY, null)
        set(value) = prefs.edit().putString(LAST_DAY, value).apply()

    override var pendingDepartures: List<String>
        get() = prefs.getString(PENDING, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        set(value) = prefs.edit().putString(PENDING, value.joinToString("\n")).apply()

    override var pendingSavingId: String?
        get() = prefs.getString(SAVING, null)
        set(value) = prefs.edit().putString(SAVING, value).apply()

    override var parkedSoc: Int?
        get() = prefs.getInt(PARKED_SOC, -1).takeIf { it in 0..100 }
        set(value) = prefs.edit().putInt(PARKED_SOC, value ?: -1).apply()

    private companion object {
        const val LAST_DAY = "last_departure_day"
        const val PENDING = "pending_departures"
        const val SAVING = "pending_saving_id"
        const val PARKED_SOC = "parked_soc"
    }
}
