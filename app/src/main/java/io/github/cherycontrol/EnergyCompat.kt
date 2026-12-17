package io.github.cheryvehiclesdk

import org.json.JSONObject

data class VehicleEnergy(val batteryPercent: Double?, val electricRange: Double?) {
    fun toJson(): JSONObject = JSONObject().put("battery_percent",batteryPercent ?: JSONObject.NULL).put("electric_range",electricRange ?: JSONObject.NULL)
    companion object {
        private val decimal=Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")
        internal fun number(value: Any?,percent: Boolean): Double? {
            val n=when(value) {
                is String -> { val s=value.trim();if(!decimal.matches(s)) return null;s.toDoubleOrNull() ?: return null }
                is Number -> value.toDouble()
                else -> return null
            }
            return n.takeIf { it.isFinite() && it>=0 && (!percent || it<=100) && (percent || it !in listOf(65535.0,4294967295.0,281474976710655.0)) }
        }
        fun fromState(state: JSONObject): VehicleEnergy = VehicleEnergy(number(state.opt("electricitySurplus"),true),number(state.opt("electricitymileage"),false) ?: number(state.opt("pureElectricRange"),false))
    }
}
val JSONObject.energy: VehicleEnergy get()=VehicleEnergy.fromState(this)
