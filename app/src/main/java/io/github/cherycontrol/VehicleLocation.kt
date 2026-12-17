package io.github.cherycontrol

import org.json.JSONObject

enum class VehicleCoordinateSystem { UNKNOWN, GCJ02, WGS84, BD09 }

data class VehicleLocation(val latitude: Double,val longitude: Double,val system: VehicleCoordinateSystem=VehicleCoordinateSystem.UNKNOWN,val reportedAt: String="") {
 init {require(latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0 && (latitude!=0.0 || longitude!=0.0)) {"车辆位置无效"}}
 companion object {
  fun parse(body: JSONObject,vin: String): VehicleLocation {
   require(Regex("[A-HJ-NPR-Z0-9]{17}").matches(vin))
   val point=body.optJSONObject("location") ?: body
   for(value in listOf(body,point)) require(value.optString("vin").let {it.isEmpty() || it==vin}) {"返回位置与车辆不匹配"}
   fun coordinate(primary: String,alias: String): Double {
    val values=listOf(primary,alias).mapNotNull {key->point.opt(key)?.takeIf {it!=JSONObject.NULL && it.toString().isNotBlank()}?.toString()?.toDoubleOrNull() ?: if(point.has(key) && !point.isNull(key) && point.optString(key).isNotBlank()) error("车辆位置格式异常") else null}
    require(values.isNotEmpty() && values.all {it.isFinite() && it==values[0]}) {"车辆坐标缺失或相互冲突"};return values[0]
   }
   val rawTypes=listOf(body,point).distinct().flatMap {j->listOf("coordinateSystem","coordinateType","coordType").mapNotNull {k->j.opt(k)?.takeIf {it!=JSONObject.NULL && it.toString().isNotBlank()}?.toString()}}
   val types=rawTypes.map {when(it.uppercase().replace("-", "").replace("_", "")) {"GCJ02","AMAP","GAODE"->VehicleCoordinateSystem.GCJ02;"WGS84","GPS"->VehicleCoordinateSystem.WGS84;"BD09","BAIDU"->VehicleCoordinateSystem.BD09;else->VehicleCoordinateSystem.UNKNOWN}}
   val type=if(types.isNotEmpty() && types.distinct().size==1) types[0] else VehicleCoordinateSystem.UNKNOWN
   // Only use a vehicle-provided time, never substitute the current phone/server time.
   val time=point.opt("time").takeIf {it is String} as? String ?: ""
   return VehicleLocation(coordinate("latitude","lat"),coordinate("longitude","lon"),type,time.take(80))
  }
 }
}
