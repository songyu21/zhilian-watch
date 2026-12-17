package io.github.cherycontrol

import org.json.JSONObject
import java.util.Locale

data class TyreReading(val id: String,val title: String,val pressureKPa: Double?,val temperatureCelsius: Double?,val warning: Boolean?=null) {
 val hasData get()=pressureKPa!=null || temperatureCelsius!=null || warning==true
 fun pressureText(unit: String)=pressureKPa?.let {String.format(Locale.ROOT,"%.1f",if(unit=="bar") it/100 else it)} ?: "—"
 val temperatureText get()=temperatureCelsius?.let {String.format(Locale.ROOT,"%.0f ℃",it)} ?: "— ℃"
 companion object {
  fun from(j: JSONObject,protocol: String=j.optString("_healthProtocol","ntsp")): List<TyreReading> {
   val health=runCatching {io.github.cheryvehiclesdk.VehicleHealth.normalize(j,protocol)}.getOrNull()
   if(health!=null) {val rows=health.getJSONArray("tyres");val names=mapOf("front_left" to ("frontLeft" to "左前"),"front_right" to ("frontRight" to "右前"),"rear_left" to ("backLeft" to "左后"),"rear_right" to ("backRight" to "右后"));return (0 until rows.length()).map {i->val r=rows.getJSONObject(i);val name=names.getValue(r.getString("position"));TyreReading(name.first,name.second,(r.opt("pressure_kpa") as? Number)?.toDouble() ?: if(protocol=="stsp") (j.opt(listOf("leftFrontTyrekPa","rightFrontTyrekPa","leftRearTyrekPa","rightRearTyrekPa")[i]) as? Number)?.toDouble()?.takeIf {it.isFinite() && it in 0.0..1000.0} else null,(r.opt("temperature_c") as? Number)?.toDouble(),r.opt("warning") as? Boolean)}}
   return legacy(j)
  }
  private fun legacy(j: JSONObject): List<TyreReading> {
   fun number(k: String,min: Double,max: Double)=j.opt(k)?.takeIf {it !is Boolean}?.toString()?.trim()?.toDoubleOrNull()?.takeIf {it.isFinite() && it in min..max}
   return listOf(listOf("frontLeft","左前","leftFrontTyrekPa","lFrontTyreTemp","lFrontTyre"),listOf("frontRight","右前","rightFrontTyrekPa","rFrontTyreTemp","rFrontTyre"),listOf("backLeft","左后","leftRearTyrekPa","lRearTyreTemp","lRearTyre"),listOf("backRight","右后","rightRearTyrekPa","rRearTyreTemp","rRearTyre")).map {(id,title,p,t,legacy)->TyreReading(id,title,if(j.has(p) && !j.isNull(p)) number(p,0.0,1000.0) else when(j.optString("tyreUnit").trim().lowercase(Locale.ROOT)) {"kpa"->number(legacy,0.0,1000.0);"bar",""->number(legacy,0.0,6.0)?.times(100);else->null},number(t,-60.0,150.0))}
  }
 }
}
data class ClosureReading(val id: String,val title: String,val kind: String,val state: String) {
 val label get()=when(state) {"closed"->"已关闭";"open"->"未关闭";else->"状态待确认"}
}
object VehicleClosures {
 fun readings(j: JSONObject,chery: Boolean=true): List<ClosureReading> {
  fun contact(v: Any?,numeric: Boolean): String {
   if(v is Boolean) return if(v) "open" else "closed"
   val s=if(v==null || v==JSONObject.NULL) "" else v.toString().trim().lowercase(Locale.ROOT)
   return when {numeric && s=="0"->"closed";numeric && s=="1"->"open";s in setOf("closed","close","已关闭","关闭")->"closed";s in setOf("open","opened","未关闭","已打开","打开","ajar")->"open";else->"unknown"}
  }
  val positions=listOf("frontLeft" to "左前","frontRight" to "右前","backLeft" to "左后","backRight" to "右后")
  val individual=VehicleWindows.readings(j)
  val windows=positions.mapIndexed {i,(id,title)->
   val state=if(!chery) (if(j.optString(id+"WindowState")=="2") "closed" else contact(j.opt(id+"WindowState"),false)) else if(individual.isNotEmpty()) when(individual[i].state) {VehicleWindowReading.State.CLOSED->"closed";VehicleWindowReading.State.UNKNOWN->"unknown";else->"open"} else when(j.optString("windowStatus")) {"0"->"closed";"1","2"->"open";else->"unknown"}
   ClosureReading(id+"Window",title+"车窗","window",state)
  }
  val doors=positions.map {(id,title)->ClosureReading(id+"Door",title+"车门","door",if(!chery && j.optString(id+"Door")=="0") "closed" else contact(j.opt(id+"Door"),chery))}
  val trunk=listOf(if(!chery && j.optString("trunkDoor")=="0") "closed" else contact(j.opt("trunkDoor"),chery),contact(j.opt("liftgateState"),false)).filter {it!="unknown"}.distinct()
  return windows+doors+ClosureReading("trunk","尾箱","trunk",trunk.singleOrNull() ?: "unknown")
 }
 fun title(readings: List<ClosureReading>): String {
  val open=readings.filter {it.state=="open"}.map {it.kind}.toSet()
  val unknown=readings.filter {it.state=="unknown"}.map {it.kind}.toSet()
  return when {open==setOf("window")->"车窗未关";open==setOf("door")->"车门未关";open==setOf("trunk")->"尾箱未关";open.isNotEmpty()->"门窗未关";unknown==setOf("window")->"车窗状态待确认";unknown==setOf("door")->"车门状态待确认";unknown==setOf("trunk")->"尾箱状态待确认";readings.isEmpty() || readings.any {it.state=="unknown"}->"门窗状态待确认";else->"门窗已关"}
 }
}
