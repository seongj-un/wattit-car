package app.wattit.car.car

import android.car.Car
import android.car.VehicleGear
import android.car.VehiclePropertyIds
import android.car.hardware.CarPropertyValue
import android.car.hardware.property.CarPropertyManager
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Every gear change as parked (P) or not. */
interface GearWatcher {
    /** Starts watching; false when it cannot (no permission, property not supported). */
    suspend fun start(onGear: (parked: Boolean) -> Unit): Boolean

    fun stop()
}

/**
 * Standard Car API `GEAR_SELECTION` (android.car.permission.CAR_POWERTRAIN), forwarding each known value.
 * The first event is the current gear (registerCallback sends it), so callers see P first when the app
 * starts parked and can tell a real P release from an app started while driving.
 */
class GearStateWatcher(context: Context) : GearWatcher {
    private val appContext = context.applicationContext
    @Volatile private var car: Car? = null
    @Volatile private var callback: CarPropertyManager.CarPropertyEventCallback? = null
    @Volatile private var manager: CarPropertyManager? = null

    override suspend fun start(onGear: (parked: Boolean) -> Unit): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val connected = car ?: Car.createCar(appContext).also { car = it }
            val properties = connected?.getCarManager(Car.PROPERTY_SERVICE) as? CarPropertyManager ?: return@runCatching false
            val listener = object : CarPropertyManager.CarPropertyEventCallback {
                override fun onChangeEvent(value: CarPropertyValue<*>) {
                    val gear = value.value as? Int ?: return
                    if (gear == VehicleGear.GEAR_UNKNOWN) return
                    onGear(gear == VehicleGear.GEAR_PARK)
                }

                override fun onErrorEvent(propertyId: Int, zone: Int) = Unit
            }
            val registered = properties.registerCallback(listener, VehiclePropertyIds.GEAR_SELECTION, 0f)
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
