package io.github.cherycontrol

import android.content.Context
import io.github.cheryvehiclesdk.*
import org.json.JSONObject
import org.json.JSONArray

/** QQ has its own session, journal and explicit-VIN membership, never shared with Chery/Zhiyun. */
class QQVehicleService(private val store: CredentialStore,config: Config,transport: HTTPTransport=NativeHTTPTransport()): VehicleGateway {
 constructor(c: Context):this(SecureStore(c),Config.bundled(c))
 private var ticketOwner=""
 @Volatile override var pending: CommandTicket?=store.read("qq.ticket")?.let {j->val o=JSONObject(j);ticketOwner=o.optString("account");VehicleService.decodeTicket(j)};private set
 private val client=CheryClient(config,DiagnosticTransport(transport,config),beforeSubmit={save(it)})
 private fun save(t: CommandTicket) {val owner=accountTag();val j=JSONObject().put("vin",t.vin).put("seq",t.seq).put("action",t.action).put("accepted",t.accepted).put("platform",t.platform).put("account",owner);store.write("qq.ticket",j.toString());ticketOwner=owner;pending=t}
 private fun clear() {store.write("qq.ticket",null);pending=null;ticketOwner=""}
 private fun <T> operation(session: Boolean=true,work: ()->T): T {
  try {val result=work();if(session) store.write("qq.session",client.exportSession().toJson());return result}
  catch(e: Exception) {
   if(session && e is CheryException && (e.kind=="authentication" || (e.kind=="http" && e.code=="401"))) {
    var cleared=true;try {store.write("qq.session",null)} catch(_: Exception) {cleared=false};client.clearSession();throw SessionExpiredException(cleared)
   }
   throw e
  }
 }
 override fun restore(): Boolean {val raw=store.read("qq.session") ?: return false;val s=Session.fromJson(raw);client.importSession(s);return s.app.optString("accessToken").isNotBlank() && Regex("[0-9]{11}").matches(s.phone)}
 override fun accountTag()="qq:"+AppUpdateProtocol.digest(client.exportSession().phone.toByteArray())
 override fun login(phone: String,secret: String,sms: Boolean) {
  require(sms) {"QQ 仅支持图片验证后的短信登录"}
  try {operation(false) {client.loginQQSMS(phone,secret);store.write("qq.session",client.exportSession().toJson())}}
  catch(e: QQLoginException) {throw QQLoginException(e.code,LoginRequestFailure.sanitize(e.serverMessage).replace(phone,"[手机号]").replace(secret,"[验证码]"))}
 }
 override fun imageChallenge(phone: String)=operation(false) {client.qqImageChallenge(phone)}
 override fun sms(phone: String,slider: JSONObject?) {require(slider?.keys()?.asSequence()?.toSet()==setOf("imageCode"));try {operation(false) {client.sendQQSMS(phone,slider!!.getString("imageCode"))}} catch(e: QQLoginException) {throw QQLoginException(e.code,LoginRequestFailure.sanitize(e.serverMessage).replace(phone,"[手机号]").replace(slider!!.getString("imageCode"),"[图片答案]"))}}
 private fun manualKey()="qq.manual."+accountTag()
 override fun vehicles(): List<JSONObject> = operation {
  val rows=client.qqVehicles().map {r->JSONObject(r.toString()).put("qqRecord",JSONObject(r.toString())).put("vin",r.getString("vinCode")).put("vehicleName",r.optString("carName").ifBlank {"QQ车辆"}.take(100)).put("platform","qq").put("provider","qq")}.toMutableList()
  check(rows.map {it.getString("vin")}.distinct().size==rows.size) {"QQ 返回重复车辆，请稍后重试"}
  store.read(manualKey())?.let {raw->val a=JSONArray(raw);require(a.length()<=8);for(i in 0 until a.length()) {val vin=a.getString(i);require(Regex("[A-HJ-NPR-Z0-9]{17}").matches(vin));if(rows.none {it.optString("vin")==vin}) rows.add(JSONObject().put("vin",vin).put("vehicleName","手动绑定QQ车辆").put("platform","qq").put("provider","qq").put("manualBinding",true))}}
  rows
 }
 private fun member(vin: String) {require(Regex("[A-HJ-NPR-Z0-9]{17}").matches(vin));check(vehicles().any {it.optString("vin")==vin}) {"车辆不在当前QQ账号绑定中"}}
 override fun bindAuthorizedVehicle(vin: String) {operation {
  require(Regex("[A-HJ-NPR-Z0-9]{17}").matches(vin));check(pending==null) {"请先处理原指令回执"}
  client.readNtspState(vin) // Read-only server authorization and returned VIN check, not registration or grant.
  val list=store.read(manualKey())?.let(::JSONArray) ?: JSONArray();val values=(0 until list.length()).map {list.getString(it)}.toMutableList();if(vin !in values) values.add(vin);require(values.size<=8);store.write(manualKey(),JSONArray(values).toString())
 }}
 override fun unbindLocalVehicle(vin: String) {operation {
  require(Regex("[A-HJ-NPR-Z0-9]{17}").matches(vin));check(pending?.vin!=vin) {"请先处理此车的原回执"}
  val list=store.read(manualKey())?.let(::JSONArray) ?: JSONArray()
  store.write(manualKey(),JSONArray((0 until list.length()).map {list.getString(it)}.filter {it!=vin}).toString())
 }}
 override fun state(vin: String)=operation {member(vin);client.readNtspState(vin).put("_healthProtocol","qq")}
 override fun mapLocation(vin: String)=operation {member(vin);val value=client.queryNtspVehicle(vin,"/asd/v1/vehicle/location") as? JSONObject ?: error("位置格式异常");VehicleLocation.parse(value,vin)}
 override fun location(vin: String)=mapLocation(vin).let {it.latitude to it.longitude}
 private fun protect(vin: String,work: ()->CommandTicket) {operation {
  check(pending==null) {"请先查询原指令回执"};member(vin)
  try {save(work())} catch(e: Exception) {if(e is CheryException && (e.kind=="business" || (e.kind=="http" && e.code!="401" && (e.code.toIntOrNull() ?: 500)<500))) clear();throw e}
 }}
 override fun submit(action: Action,vin: String,temperature: Int,minutes: Int) {
  val code=actions[action] ?: error("QQ 暂不开放此操作")
  if(action==Action.AIR_ON) require(temperature==25 && minutes==5) {"QQ空调目前固定为25℃、5分钟"}
  protect(vin) {client.qqControl(vin,code)}
 }
 override fun submitConfigured(control: ConfiguredControl,vin: String) {ConfiguredControl.validate(control,"qq");val action=ConfiguredControl.basics[control.action] ?: error("请从QQ状态开关入口操作");submit(action,vin,25,5)}
 override fun submitChargePlan(vin: String,plan: QQChargePlan) {plan.validate();protect(vin) {client.setQQChargeSchedule(vin,plan.start,plan.end,listOf(1,2,3,4,5,6,7),plan.enabled,plan.planEnabled)}}
 override fun readData(key: String,vin: String,parameters: JSONObject): Any? = operation {
  require(parameters.length()==0);member(vin)
  when(key) {"state"->client.readNtspState(vin);"charge"->client.qqChargeSchedule(vin);"location"->client.queryNtspVehicle(vin,"/asd/v1/vehicle/location");else->error("QQ暂不支持此数据")}
 }
 override fun receipt(wait: Boolean): CommandResult = operation {
  val t=pending ?: error("没有待确认指令");check(ticketOwner==accountTag()) {"原回执属于另一QQ账号，请切回原账号或核实后处理旧记录"};member(t.vin);check(t.seq.isNotBlank()) {"没有服务端序号，请先核实车辆状态"}
  (if(wait) client.waitForCommand(t) else client.commandResult(t)).also {if(it.status in listOf("success","failed")) clear()}
 }
 override fun dismissPending(expected: CommandTicket) {check(pending==expected) {"待确认指令已变化"};clear()}
 override fun logout() {store.write("qq.session",null);client.clearSession()}
 companion object {
  val actions=mapOf(Action.LOCK to "lock",Action.UNLOCK to "unlock",Action.OPEN to "window_open",Action.CLOSE to "window_close",Action.VENT to "window_vent",Action.AIR_ON to "air_on",Action.AIR_OFF to "air_off")
  @Volatile private var instance: QQVehicleService?=null
  @Synchronized fun shared(c: Context)=instance ?: QQVehicleService(c.applicationContext).also {instance=it}
 }
}

data class QQChargePlan(val start: String,val end: String,val enabled: Boolean=true,val planEnabled: Boolean=true) {
 fun validate() {fun minute(s: String): Int {require(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]").matches(s));return s.substring(0,2).toInt()*60+s.substring(3).toInt()};require(minute(start)!=minute(end)) {"预约起止时间不能相同"}}
}
