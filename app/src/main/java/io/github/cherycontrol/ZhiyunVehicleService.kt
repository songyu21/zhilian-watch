package io.github.cherycontrol
import android.content.Context
import io.github.cheryvehiclesdk.*
import org.json.JSONObject

/** Independent credentials, stable device identity, and a write-ahead command journal. */
class ZhiyunVehicleService(private val store: CredentialStore,transport: HTTPTransport): VehicleGateway {
 constructor(c: Context):this(SecureStore(c),DiagnosticTransport(NativeHTTPTransport(),Config.bundled(c)))
 private val boundedTransport=object: HTTPTransport {override fun request(method: String,url: String,headers: Map<String,String>,body: String?,timeoutMillis: Int)=transport.request(method,url,headers,body,minOf(timeoutMillis,12000))}
 private var client: ZhiyunClient
 @Volatile override var pending: CommandTicket?=store.read("zhiyun.ticket")?.let(VehicleService::decodeTicket);private set
 init {
  val session=store.read("zhiyun.session")?.let(ZhiyunSession::fromJson) ?: ZhiyunSession()
  store.write("zhiyun.session",session.toJson()) // identity must survive rejected/expired logins
  client=ZhiyunClient(session,boundedTransport)
  pending?.takeIf {it.seq.isNotBlank()}?.let {client.restoreTicket(sdkTicket(it))}
 }
 private fun <T> operation(work: ()->T): T {
  try {val result=work();store.write("zhiyun.session",client.exportSession().toJson());return result}
  catch(e: Exception) {
   if(e is ZhiyunException && (e.code in listOf("0406","401") || e.kind=="authentication")) {
    var cleared=true
    try {store.write("zhiyun.session",ZhiyunSession(client.exportSession().deviceId).toJson())} catch(_: Exception) {cleared=false}
    val identity=ZhiyunSession(client.exportSession().deviceId);client=ZhiyunClient(identity,boundedTransport)
    pending?.takeIf {it.seq.isNotBlank()}?.let {client.restoreTicket(sdkTicket(it))}
    throw SessionExpiredException(cleared)
   }
   runCatching {store.write("zhiyun.session",client.exportSession().toJson())};throw e
  }
 }
 override fun restore()=client.exportSession().globalId.isNotBlank()
 override fun accountTag()="zhiyun:"+AppUpdateProtocol.digest((store.read("zhiyun.phone") ?: "").toByteArray())
 override fun login(phone: String,secret: String,sms: Boolean) {check(sms) {"智云互联请使用验证码登录"};operation {
  client.login(phone,secret)
  try {store.write("zhiyun.phone",phone)} catch(e: Exception) {val identity=ZhiyunSession(client.exportSession().deviceId);client=ZhiyunClient(identity,boundedTransport);pending?.takeIf {it.seq.isNotBlank()}?.let {client.restoreTicket(sdkTicket(it))};throw e}
 }}
 override fun sms(phone: String,slider: JSONObject?) {operation {client.sendLoginCode(phone)}}
 override fun sendDeviceCode(phone: String) {operation {client.sendDeviceCode(phone)}}
 override fun verifyDevice(phone: String,code: String) {operation {client.verifyDevice(phone,code)}}
 override fun vehicles(): List<JSONObject> = operation {
  val a=client.vehicles();(0 until a.length()).map {i->
   val c=JSONObject(a.getJSONObject(i).toString());require(Regex("[A-HJ-NPR-Z0-9]{17}").matches(c.optString("vin")));val name=listOf("vehicleName","carName","modelName","typeDesc").map {c.optString(it)}.firstOrNull {it.isNotBlank()} ?: "我的智云车辆"
   c.put("vehicleName",name).put("platform","zhiyun").put("powertrain",VehicleCapabilities.profile(c,"zhiyun0300").optString("powertrain"))
  }
 }
 override fun state(vin: String): JSONObject=operation {
  check(vehicles().any {it.optString("vin")==vin}) {"车辆不属于当前账号"}
  val raw=client.vehicleState(vin);check(raw.optString("vin")==vin) {"返回车辆不匹配"}
  val n=ZhiyunResponses.state(raw)
  fun binary(key: String,on: String,off: String)=when(n.optString(key)) {on->"1";off->"0";else->""}
  JSONObject(raw.toString()).put("_healthProtocol","zhiyun0300").put("doorLock",binary("door_lock","unlocked","locked"))
   .put("engineState",binary("engine","on","off"))
   .put("airState",when(n.optString("air")) {"on"->"0";"off"->"1";else->""})
   .put("windowStatus","").put("mileageSurplus",n.opt("remaining_range")).put("oilSurplus",n.opt("fuel_percent"))
   .put("odometer",n.opt("odometer")).put("time",n.optString("data_time").takeUnless {it=="null"} ?: "")
   .put("electricitySurplus",n.opt("battery_percent")).put("electricitymileage",n.opt("electric_range")).also {out->
    VehicleClosures.readings(raw,false).filter {it.kind=="window"}.forEach {r->val key=r.id.removeSuffix("Window")+"WindowState";if(raw.has(key)) out.put(key,when(r.state) {"closed"->"closed";"open"->"open";else->"unknown"})}
   }
 }
 override fun location(vin: String): Pair<Double,Double> = error("智云互联暂不支持位置查询")
 private fun save(ticket: CommandTicket) {store.write("zhiyun.ticket",JSONObject().put("vin",ticket.vin).put("seq",ticket.seq).put("action",ticket.action).put("accepted",ticket.accepted).put("platform",2).toString());pending=ticket}
 override fun submit(action: Action,vin: String,temperature: Int,minutes: Int) {operation {
  check(pending==null) {"请先查询原指令回执"}
  val car=vehicles().singleOrNull {it.optString("vin")==vin} ?: error("车辆不属于当前账号")
  val command=command(action,car,temperature,minutes);command.wire()
  save(CommandTicket(vin,"",action.name,false,2))
  try {
   val accepted=client.submit(command,vin,"native_passwordless")
   val ticket=CommandTicket(vin,accepted.sequence,action.name,true,2)
   pending=ticket;save(ticket)
  } catch(e: Exception) {
   if(e is ZhiyunException && e.kind=="service") {store.write("zhiyun.ticket",null);pending=null}
   throw e
  }
 }}
 override fun readData(key: String,vin: String,parameters: JSONObject): Any? = operation {
  require(parameters.length()==0)
  check(vehicles().any {it.optString("vin")==vin}) {"车辆不属于当前账号"}
  when(key) {"state"->state(vin);"permissions"->client.permissions(vin);else->error("智云不支持此数据类型")}
 }
 override fun submitConfigured(control: ConfiguredControl,vin: String) {operation {
  check(pending==null) {"请先查询原指令回执"};ConfiguredControl.validate(control,"zhiyun")
  val car=vehicles().singleOrNull {it.optString("vin")==vin} ?: error("车辆不属于当前账号")
  val name=when(control.action) {"zhiyun:sunroofOpen"->"sunroof_open";"zhiyun:sunroofVent"->"sunroof_vent";"zhiyun:sunroofClose"->"sunroof_close";"zhiyun:trunkUnlock"->"trunk_unlock";else->error("不支持的操作")}
  if(name=="trunk_unlock") check(VehicleCapabilities.zhiyunPermission(client.permissions(vin),listOf("2","205","20502"))==true) {"服务端未确认后备箱解锁权限"}
  else check(car.optString("sunroofType") in listOf("0","1")) {"缺少有效天窗类型，未发送指令"}
  val command=ZhiyunCommand(name,sunroofType=if(name.startsWith("sunroof")) car.getInt("sunroofType") else null);command.wire()
  save(CommandTicket(vin,"",control.action,false,2))
  try {val accepted=client.submit(command,vin,"native_passwordless");save(CommandTicket(vin,accepted.sequence,control.action,true,2))}
  catch(e: Exception) {if(e is ZhiyunException && e.kind=="service") {store.write("zhiyun.ticket",null);pending=null};throw e}
 }}
 override fun receipt(wait: Boolean): CommandResult = operation {
  val t=pending ?: error("没有待确认指令");if(t.seq.isBlank()) throw PendingReceiptUnavailable();check(vehicles().any {it.optString("vin")==t.vin}) {"原指令车辆不属于当前账号"}
  // Bound each transport call as well as the overall polling window.
  val end=System.nanoTime()+50_000_000_000L
  var value=client.receipt(sdkTicket(t))
  while(wait && value.status=="pending" && System.nanoTime()<end) {Thread.sleep(3000);value=client.receipt(sdkTicket(t))}
  val status=when(value.status) {"succeeded"->"success";"failed"->"failed";else->"pending"}
  if(status in listOf("success","failed")) {store.write("zhiyun.ticket",null);pending=null}
  CommandResult(status,value.result,message=(if(value.status=="requires_vehicle_confirmation") "需核实车辆实际状态，不能判定成功。" else "")+value.message)
 }
 override fun dismissPending(expected: CommandTicket) {check(pending==expected);store.write("zhiyun.ticket",null);pending=null;client.acknowledgeVehicleChecked()}
 override fun logout() {val old=client.exportSession();store.write("zhiyun.session",ZhiyunSession(old.deviceId).toJson());client=ZhiyunClient(ZhiyunSession(old.deviceId),boundedTransport);pending?.takeIf {it.seq.isNotBlank()}?.let {client.restoreTicket(sdkTicket(it))}}
 companion object {
  @Volatile private var instance: ZhiyunVehicleService?=null
  @Synchronized fun shared(c: Context)=instance ?: ZhiyunVehicleService(c.applicationContext).also {instance=it}
  fun command(action: Action,car: JSONObject,temp: Int,minutes: Int): ZhiyunCommand {
   check(!(car.optString("engineType")=="1" && action in listOf(Action.START,Action.STOP))) {"纯电车型不支持燃油发动机启停。"}
   val name=when(action) {Action.LOCK->"lock";Action.UNLOCK->"unlock";Action.FIND->"find_car";Action.START->"engine_on";Action.STOP->"engine_off";Action.CLOSE->"window_close";Action.OPEN->"window_open";Action.VENT->"window_vent";Action.AIR_ON->"air_on";Action.AIR_OFF->"air_off";else->error("智云电动尾门尚未开放")}
   if(action in listOf(Action.AIR_ON,Action.AIR_OFF)) {check(car.optString("airType")=="1") {"该车空调类型尚未验证"};if(action==Action.AIR_ON) require(temp in 16..30 && minutes in listOf(5,10,15)) {"智云空调仅支持 5、10、15 分钟"}}
   return ZhiyunCommand(name,if(action==Action.START) 15 else minutes,temp)
  }
  private fun sdkTicket(t: CommandTicket)=ZhiyunTicket(t.vin,t.seq,when {t.action=="zhiyun:trunkUnlock"->"1106";t.action.startsWith("zhiyun:sunroof")->"1109";else->command(Action.valueOf(t.action),JSONObject().put("airType",1),24,10).wire().first})
 }
}
