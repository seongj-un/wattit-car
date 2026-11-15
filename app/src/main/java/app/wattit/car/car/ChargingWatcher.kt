package app.wattit.car.car

import android.car.Car
import android.car.VehicleGear
import android.car.VehiclePropertyIds
import android.car.hardware.CarPropertyValue
import android.car.hardware.property.CarPropertyManager
import android.car.hardware.property.EvChargeState
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Tells when the car starts charging. */
interface ChargingWatcher {
    /** Starts watching; false when it cannot (permission not granted, property not supported). */
    suspend fun start(onCharging: () -> Unit): Boolean

    fun stop()
}

/**
 * Standard Car API `EV_CHARGE_STATE` (android.car.permission.CAR_ENERGY, a dangerous permission asked when the
 * driver first uses the leak check). Only `STATE_CHARGING` counts; `STATE_FULLY_CHARGED` means not charging.
 * Fires once per change into charging, including a first value that is already charging.
 */
class EvChargeStateWatcher(context: Context) : ChargingWatcher {
    private val appContext = context.applicationContext
    @Volatile private var car: Car? = null
    @Volatile private var manager: CarPropertyManager? = null
    @Volatile private var callback: CarPropertyManager.CarPropertyEventCallback? = null

    override suspend fun start(onCharging: () -> Unit): Boolean = withContext(Dispatchers.IO) {
        if (callback != null) return@withContext true
        runCatching {
            val connected = car ?: Car.createCar(appContext).also { car = it }
            val properties = connected?.getCarManager(Car.PROPERTY_SERVICE) as? CarPropertyManager ?: return@runCatching false
            var charging = false
            val listener = object : CarPropertyManager.CarPropertyEventCallback {
                override fun onChangeEvent(value: CarPropertyValue<*>) {
                    val state = value.value as? Int ?: return
                    val now = state == EvChargeState.STATE_CHARGING
                    if (now && !charging) onCharging()
                    charging = now
                }

                override fun onErrorEvent(propertyId: Int, zone: Int) = Unit
            }
            val registered = properties.registerCallback(listener, VehiclePropertyIds.EV_CHARGE_STATE, 0f)
            if (registered) {
                manager = properties
                callback = listener
            }
            registered
        }.getOrDefault(false)
    }

    override fun stop() {
        val listener = callback
        callback = null
        if (listener != null) runCatching { manager?.unregisterCallback(listener) }
        runCatching { car?.disconnect() }
        car = null
    }
}

/** Whether the car is in P right now (standard `GEAR_SELECTION`); null when it cannot be read. */
class GearReader(context: Context) {
    private val appContext = context.applicationContext

    suspend fun isParked(): Boolean? = withContext(Dispatchers.IO) {
        runCatching {
            val car = Car.createCar(appContext) ?: return@runCatching null
            try {
                val properties = car.getCarManager(Car.PROPERTY_SERVICE) as? CarPropertyManager ?: return@runCatching null
                properties.getIntProperty(VehiclePropertyIds.GEAR_SELECTION, 0) == VehicleGear.GEAR_PARK
            } finally {
                car.disconnect()
            }
        }.getOrNull()
    }
}
