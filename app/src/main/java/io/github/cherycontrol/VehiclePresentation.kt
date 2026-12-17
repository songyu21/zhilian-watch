package io.github.cherycontrol

import org.json.JSONObject
import io.github.cheryvehiclesdk.VehicleCapabilities
import io.github.cheryvehiclesdk.energy

/** Provider-specific powertrain evidence; never interpret Chery engineType as Zhiyun. */
object VehiclePresentation {
 private fun one(raw: Any?)=raw=="1" || (raw is Number && raw.toDouble()==1.0)
 fun powertrain(car: JSONObject): String = when {
  car.optString("platform")=="zhiyun" -> VehicleCapabilities.profile(car,"zhiyun0300").optString("powertrain")
  car.optString("platform")=="qq" || one(car.opt("powerType")) -> "electric"
  else -> car.optString("powertrain").ifBlank {VehicleCapabilities.profile(car,"chery").optString("powertrain")}
 }
 fun electric(car: JSONObject)=powertrain(car)=="electric"
 fun allows(action: Action,car: JSONObject)=ConfiguredControl.allows("basic:"+action.name,car.optString("platform")) && !(electric(car) && action in listOf(Action.START,Action.STOP))
 fun requireAction(action: Action,car: JSONObject) {check(allows(action,car)) {"当前车型不支持此操作；纯电车型请使用对应电源控制。"}}
 fun configured(c: ConfiguredControl,car: JSONObject) {ConfiguredControl.validate(c,car.optString("platform"));check(!(electric(car) && (c.action=="engine" || c.action=="toggle:ENGINE" || ConfiguredControl.basics[c.action] in listOf(Action.START,Action.STOP)))) {"纯电车型不支持燃油发动机启停。"}}
 fun snapshot(raw: JSONObject,platform: String): JSONObject {
  if(platform!="2") return raw
  val out=JSONObject(raw.toString()).put("_healthProtocol","stsp");val unmapped=JSONObject()
  val fields=listOf("engineState","airState","windowStatus")+listOf("frontLeft","frontRight","backLeft","backRight").flatMap {listOf(it+"Door",it+"WindowState")}
  fields.forEach {if(out.has(it)) {unmapped.put(it,out.get(it));out.remove(it)}}
  if(unmapped.length()>0) out.put("stspUnmappedTelemetry",unmapped)
  if(out.optString("time").isBlank()) {
   fun timestamp(key: String): Long? {val text=out.optString(key);if(!Regex("(?:[0-9]{10}|[0-9]{13})").matches(text)) return null;val value=text.toLongOrNull() ?: return null;val seconds=if(text.length==13) value/1000 else value;return seconds.takeIf {it in 946684800L..4102444800L}?.times(1000)}
   val ms=timestamp("acquisitionTime") ?: timestamp("uploadTime")
   if(ms!=null) out.put("time",java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.CHINA).format(java.util.Date(ms)))
  }
  return out
 }
 fun number(raw: Any?,percent: Boolean=false): String {val n=raw?.toString()?.toDoubleOrNull();return if(n!=null && n.isFinite() && n>=0 && n !in listOf(65535.0,4294967295.0,281474976710655.0) && (!percent || n<=100)) if(n%1==0.0) n.toLong().toString() else n.toString() else "—"}
 fun averageFuel(state: JSONObject): String {
  val n=state.opt("averageFuel")?.toString()?.trim()?.toDoubleOrNull()
  return if(n!=null && n.isFinite() && n>=0 && n<65535) number(n) else "—"
 }
 fun battery(state: JSONObject): String {
  val primary=number(state.energy.batteryPercent,true)
  if(primary!="—") return primary
  for(k in listOf("soc","batterySoc","powerSurplus","surplusPower","batteryLevel")) {
   val v=number(state.opt(k),true)
   if(v!="—") return v
  }
  return "—"
 }
 fun range(state: JSONObject): String {
  val primary=number(state.energy.electricRange)
  if(primary!="—") return primary
  for(k in listOf("comprehensiveMileage","comprehensiveMileageCltc","electricitymileageCltc","electricitymileageWltc","mileageSurplus")) {
   val v=number(state.opt(k))
   if(v!="—") return v
  }
  return "—"
 }
}
