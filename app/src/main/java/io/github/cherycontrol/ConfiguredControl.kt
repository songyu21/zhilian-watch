package io.github.cherycontrol

import org.json.JSONObject
import org.json.JSONArray
import io.github.cheryvehiclesdk.ControlCatalog
import java.util.UUID

/** Local presentation configuration; credentials and target identity are never editable. */
data class ConfiguredControl(val id: String=UUID.randomUUID().toString(),val title: String,val action: String,val parameters: JSONObject=JSONObject(),val width: Int=6,val height: Int=4,val column: Int=0,val row: Int=0) {
 fun json()=JSONObject().put("id",id).put("title",title).put("action",action).put("parameters",parameters).put("width",width).put("height",height).put("column",column).put("row",row)
 companion object {
  val basics=Action.values().associateBy {"basic:"+it.name}
  const val QQ_CHARGE_PAGE="page:qq_charge_schedule"
  val extras=linkedMapOf(QQ_CHARGE_PAGE to "预约充电","zhiyun:sunroofOpen" to "打开天窗","zhiyun:sunroofVent" to "天窗通风","zhiyun:sunroofClose" to "关闭天窗","zhiyun:trunkUnlock" to "后备箱解锁")
  fun allows(action: String,platform: String)=when {action.startsWith(STSPFeatureOptions.PREFIX)->platform=="2" && STSPFeatureOptions.feature(action)!=null;action=="seat"->platform in setOf("0","1","2");platform=="qq"->action in setOf(QQ_CHARGE_PAGE,"toggle:LOCK","toggle:AIR","toggle:WINDOW") || basics[action] in QQVehicleService.actions.keys;action in StatefulControl.configured->platform in listOf("0","1","2","zhiyun") && !(platform=="2" && action!="toggle:LOCK") && !(platform=="zhiyun" && action=="toggle:WINDOW");action in basics-> platform in listOf("0","1","2","zhiyun") && !(platform=="zhiyun" && basics[action] in listOf(Action.TAIL_OPEN,Action.TAIL_CLOSE));platform=="zhiyun"->action in extras;platform=="2"->action in setOf("lock","engine","window","tailgate","air","seat","find_car","sunroof","charge_start_stop_control","steering_wheel_control");platform=="1"->action in setOf("lock","engine","window","tailgate","find_car","air");platform=="0"->ControlCatalog.all().has(action);else->false}
  fun validate(c: ConfiguredControl,platform: String) {
   require(allows(c.action,platform) && c.title.isNotBlank() && c.title.length<=30)
   require(c.width in 1..12 && c.height in 1..12 && c.column in 0..12-c.width && c.row in 0..1000)
   require(c.parameters.toString().toByteArray().size<=65536)
   fun safe(value: Any?) {when(value) {is JSONObject->value.keys().forEach {k->require(k.lowercase() !in setOf("vin","seq","clienttype","userid","path") && !k.contains("password",true) && !k.contains("token",true));safe(value.opt(k))};is JSONArray->(0 until value.length()).forEach {safe(value.opt(it))}}};safe(c.parameters)
   if(c.action.startsWith(STSPFeatureOptions.PREFIX)) {STSPFeatureOptions.validate(c.action,c.parameters);return}
   if(c.action=="seat") {require(c.parameters.keys().asSequence().any {it!="times"});c.parameters.keys().forEach {k->if(k!="times") {require(k in ControlParameterOptions.seatKeys(platform));val v=c.parameters.opt(k);require(v is String && v in (0..if(k.startsWith("thr"))4 else 3).map {it.toString()})}};if(platform=="2") {require(!c.parameters.has("times"));val keys=c.parameters.keys().asSequence().toList();require(!(keys.any {it.endsWith("Heating")} && keys.any {it.endsWith("Airy")}))}}
   if(platform=="2" && c.action !in basics && c.action !in StatefulControl.configured) require(c.parameters.keys().asSequence().all {it in stspFields(c.action)})
   if(c.action in basics || c.action in extras || c.action in StatefulControl.configured) require(c.parameters.length()==0) else io.github.cheryvehiclesdk.CheryClient.validateControl(c.action,ControlCatalog.validated(c.action,c.parameters))
  }
  fun stspFields(action: String)=when(action) {"lock"->setOf("lockType");"engine","window","tailgate"->setOf("controlType");"air"->setOf("airType","airControlType","temperature");"seat"->ControlParameterOptions.seatKeys("2");"sunroof"->setOf("controlType","skylightType");"find_car","charge_start_stop_control"->setOf("controlType");"steering_wheel_control"->setOf("controlType","level");else->STSPFeatureOptions.spec(action)?.getJSONObject("fields")?.keys()?.asSequence()?.toSet() ?: emptySet()}
  fun parse(j: JSONObject)=ConfiguredControl(j.getString("id"),j.getString("title"),j.getString("action"),j.getJSONObject("parameters"),j.optInt("width",6).coerceIn(1,12),j.optInt("height",4).coerceIn(1,12),j.optInt("column").coerceAtLeast(0),j.optInt("row").coerceIn(0,1000))
 }
}

