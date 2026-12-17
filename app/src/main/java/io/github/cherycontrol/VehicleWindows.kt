package io.github.cherycontrol

import org.json.JSONObject

/** Individual-window telemetry has its own enum: 2 closed, 1 not closed (not fully open/vent). */
data class VehicleWindowReading(val position: String,val state: State,val raw: String) {
 enum class State { CLOSED,NOT_CLOSED,OPEN,VENT,UNKNOWN }
 val label get()=when(state) {State.CLOSED->"已关闭";State.NOT_CLOSED->"未关闭";State.OPEN->"已打开";State.VENT->"通风中";State.UNKNOWN->if(raw.isEmpty()) "未上报" else "未识别（$raw）"}
 val attention get()=state in listOf(State.NOT_CLOSED,State.OPEN,State.VENT)
}
object VehicleWindows {
 private val fields=linkedMapOf("frontLeftWindowState" to "左前","frontRightWindowState" to "右前","backLeftWindowState" to "左后","backRightWindowState" to "右后")
 fun readings(json: JSONObject): List<VehicleWindowReading> {
  val values=fields.map {(field,title)->
   val value=json.opt(field)
   val raw=when {value==null || value==JSONObject.NULL->"";value is Number && value.toDouble().isFinite() && value.toDouble()%1==0.0->value.toLong().toString();else->value.toString()}.trim().take(24)
   val state=when(raw.lowercase()) {"1"->VehicleWindowReading.State.NOT_CLOSED;"0","2","closed","close","已关闭","关闭"->VehicleWindowReading.State.CLOSED;"3","open","opened","已打开","打开"->VehicleWindowReading.State.OPEN;"vent","ventilation","通风中","通风"->VehicleWindowReading.State.VENT;else->VehicleWindowReading.State.UNKNOWN}
   VehicleWindowReading(title,state,raw)
  }
  return if(values.any {it.raw.isNotEmpty()}) values else emptyList()
 }
 fun summary(json: JSONObject): String? {
  val windows=readings(json)
  if(windows.isEmpty()) return mapOf("0" to "已关闭","1" to "已打开","2" to "通风中")[json.optString("windowStatus")]
  if(windows.any {it.state==VehicleWindowReading.State.UNKNOWN}) return "部分状态未知"
  return when {
   windows.all {it.state==VehicleWindowReading.State.CLOSED}->"已关闭"
   windows.all {it.state==VehicleWindowReading.State.NOT_CLOSED}->"未关闭"
   windows.all {it.state==VehicleWindowReading.State.OPEN}->"已打开"
   windows.all {it.state==VehicleWindowReading.State.VENT}->"通风中"
   else->"部分开启"
  }
 }
}
