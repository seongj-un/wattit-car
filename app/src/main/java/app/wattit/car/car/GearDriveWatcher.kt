package app.wattit.car.car

import android.car.Car
import android.car.VehicleGear
import android.car.VehiclePropertyIds
import android.car.hardware.CarPropertyValue
import android.car.hardware.property.CarPropertyManager
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Tells when the car starts driving. */
interface DriveWatcher {
    /** Starts watching; false when it cannot (no permission, property not supported). */
    suspend fun start(onDriving: () -> Unit): Boolean

    fun stop()
}

/**
 * Standard Car API `GEAR_SELECTION` (android.car.permission.CAR_POWERTRAIN). The Pleos Gear API is @hide and
 * deprecated in favor of this property. Any gear other than P counts as driving, including a first value
 * that is already D. `registerCallback` is used because `subscribePropertyEvents` is not in API 34.
 */
class GearDriveWatcher(context: Context) : DriveWatcher {
    private val appContext = context.applicationContext
    @Volatile
    private var car: Car? = null
    @Volatile
    private var callback: CarPropertyManager.CarPropertyEventCallback? = null
    @Volatile
    private var manager: CarPropertyManager? = null

    override suspend fun start(onDriving: () -> Unit): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val connected = car ?: Car.createCar(appContext).also { car = it }
            val properties = connected?.getCarManager(Car.PROPERTY_SERVICE) as? CarPropertyManager ?: return@runCatching false
            var fired = false
            val listener = object : CarPropertyManager.CarPropertyEventCallback {
                override fun onChangeEvent(value: CarPropertyValue<*>) {
                    val gear = value.value as? Int ?: return
                    if (gear != VehicleGear.GEAR_PARK && gear != VehicleGear.GEAR_UNKNOWN && !fired) {
                        fired = true
                        onDriving()
                    }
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
