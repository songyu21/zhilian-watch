package io.github.cherycontrol
import io.github.cheryvehiclesdk.STSPFeatures
import org.json.JSONObject
import org.json.JSONArray

/** Only named features with confirmed human-readable fields enter the app. */
object STSPFeatureOptions {
 const val PREFIX="stspFeature:"
 val switches=linkedMapOf("rapid_cool" to "快速降温","rapid_heat" to "快速升温","air_clean" to "座舱清洁","high_temperature_sterilize" to "高温杀菌","green_cabin" to "健康座舱","pet_mode" to "宠物模式","sentinel_mode" to "哨兵模式","defense_mode" to "防御模式","camping_mode" to "露营模式","vehicle_power" to "整车电源","phev_power" to "混动电源","air_purifier" to "空气净化","charging_flap" to "充电口盖","charging_port_lock" to "充电枪锁","nap_mode" to "小憩模式","battery_preheat" to "电池预热","low_beam" to "近光灯")
 val names=switches+mapOf("charge_limit" to "充电上限","welcome_light" to "迎宾灯效","vehicle_inspection" to "车辆自检")
 fun feature(action: String)=action.takeIf {it.startsWith(PREFIX)}?.removePrefix(PREFIX)?.takeIf {it in names}
 fun normalized(action: String,params: JSONObject)=JSONObject(params.toString()).apply {if(feature(action)=="welcome_light" && opt("enabled") is Number && getInt("enabled")==0)remove("mode")}
 fun validate(action: String,params: JSONObject) {val f=feature(action) ?: error("不支持的STSP功能");STSPFeatures.command(f,normalized(action,params))}
 fun hint(action: String)=when(feature(action)) {"charge_limit"->"设置充电上限可能立即启动充电，请确认车辆及充电连接状态。";"high_temperature_sterilize"->"请确保车内无人、无宠物及不耐高温物品。";else->"仅适用于配备此功能的 STSP 车型，可能联动空调或电源，以实际配置及回执为准。"}
 fun spec(action: String): JSONObject? {
  val f=feature(action) ?: return null;val fields=JSONObject()
  fun field(key: String,values: List<String>,required: Boolean) {fields.put(key,JSONObject().put("type","integer").put("required",required).put("enum",JSONArray(values)))}
  if(f in switches || f=="welcome_light")field("enabled",listOf("0","1"),true)
  if(f=="charge_limit")field("soc",(0..100).map{it.toString()},true)
  if(f=="welcome_light")field("mode",listOf("1","2","3"),false)
  return JSONObject().put("fields",fields).put("constants",JSONObject()).put("label",names.getValue(f))
 }
}
object ControlParameterOptions {
 val seats=linkedMapOf("mSeat" to "主驾驶","pSeat" to "副驾驶","blSeat" to "二排左侧","bmSeat" to "二排中间","brSeat" to "二排右侧","thrLeftSeat" to "三排左侧","thrRightSeat" to "三排右侧")
 fun summary(c: ConfiguredControl)=if(c.parameters.length()==0)"无额外设置" else c.parameters.keys().asSequence().joinToString("；") {k->val v=c.parameters.optString(k);val label=label(k) ?: mapOf("enabled" to "开关","soc" to "充电上限","mode" to "灯效方案","times" to "时长","temperature" to "温度","skylightType" to "天窗类型","controlType" to "操作")[k] ?: k;label+"："+(choices(c.action,k)?.find {it.first==v}?.second ?: v.take(80))}
 fun seatKeys(platform: String)=seats.keys.flatMap {s->if(platform!="0" && s.startsWith("thr"))emptyList() else listOf(s+"Heating")+(if(platform!="2" || s in setOf("mSeat","pSeat"))listOf(s+"Airy")else emptyList())}.toSet()
 fun label(key: String)=seats.keys.firstOrNull {key==it+"Heating" || key==it+"Airy"}?.let {seats.getValue(it)+(if(key.endsWith("Heating"))"加热" else "通风")}
 fun grade(value: String)=mapOf("0" to "关闭","1" to "低档","2" to "中档","3" to "高档","4" to "最高档")[value] ?: value
 fun choices(action: String,key: String): List<Pair<String,String>>? {
  if(action=="seat" && seats.keys.any {key==it+"Heating" || key==it+"Airy"})return (0..if(key.startsWith("thr"))4 else 3).map {it.toString() to grade(it.toString())}
  if(STSPFeatureOptions.feature(action)!=null)return when(key) {"enabled"->when(STSPFeatureOptions.feature(action)) {"charging_flap"->listOf("0" to "关闭口盖","1" to "打开口盖");"charging_port_lock"->listOf("0" to "解锁充电枪","1" to "锁定充电枪");else->listOf("0" to "关闭","1" to "开启")};"soc"->(0..100).map {it.toString() to "$it%"};"mode"->(1..3).map {it.toString() to "灯效方案 $it"};else->null}
  return when(key) {"airControlType"->listOf("0" to "关闭空调","1" to "开启空调");"lockType"->listOf("0" to "锁车","1" to "解锁");"frontDefrosting","frontWindshieldHeat"->listOf("0" to "关闭除霜","1" to "开启除霜");"controlType"->when(action) {"window","sunroof"->listOf("0" to "关闭","1" to "打开","2" to "通风");"engine"->listOf("0" to "熄火","1" to "启动");"tailgate"->listOf("0" to "关闭尾门","1" to "打开尾门");"find_car"->listOf("3" to "鸣笛闪灯");"charge_start_stop_control"->listOf("0" to "停止充电","1" to "开始充电");"steering_wheel_control"->listOf("0" to "关闭加热","1" to "开启加热");else->null};"times"->listOf(5,10,15,20,30).map {it.toString() to "$it 分钟"};"temperature"->(16..30).map {it.toString() to "$it ℃"};"skylightType"->listOf("0" to "标准天窗");else->null}
 }
}
