package io.github.cherycontrol

import android.content.Context
import io.github.cheryvehiclesdk.*
import org.json.JSONObject

class SessionExpiredException(val credentialsCleared: Boolean): Exception("登录已过期，请重新登录")
class PendingReceiptUnavailable: Exception("未取得服务端回执编号，请核实车况后处理旧记录，切勿重复发送")

enum class Action(val title: String) {
    LOCK("锁车"), UNLOCK("解锁"), FIND("鸣笛闪灯"), START("启动发动机 · 15 分钟"), STOP("熄火"),
    CLOSE("关窗"), VENT("车窗通风"), OPEN("开窗"), TAIL_OPEN("打开尾门"), TAIL_CLOSE("关闭尾门"), AIR_ON("开启空调"), AIR_OFF("关闭空调")
}
class VehicleService(private val store: CredentialStore, config: Config, transport: HTTPTransport = NativeHTTPTransport(),private val loginChannel: CheryLoginChannel = CheryLoginChannel.APP): VehicleGateway {
    constructor(context: Context): this(CheryChannelStore(SecureStore(context),CheryLoginSettings.mini(context)), Config.bundled(context),loginChannel=CheryLoginSettings.channel(context))
    @Volatile override var pending: CommandTicket? = store.read("ticket")?.let { decodeTicket(it) }; private set
    private val client = CheryClient(config, DiagnosticTransport(LoginDiagnosticsTransport(transport), config), beforeSubmit = { saveTicket(it) },loginChannel=loginChannel)
    private fun saveTicket(ticket: CommandTicket) {
        store.write("ticket", JSONObject().put("vin",ticket.vin).put("seq",ticket.seq).put("action",ticket.action).put("accepted",ticket.accepted).put("platform",ticket.platform).toString())
        pending = ticket
        DiagnosticLog.current?.record("command.ticket",JSONObject().put("vin",ticket.vin).put("seq",ticket.seq).put("platform",ticket.platform).put("action",ticket.action))
    }
    private fun clearTicket() { store.write("ticket", null); pending = null }
    private fun <T> operation(requiresSession: Boolean=true,work: () -> T): T {
        try {
            val result=work()
            store.write("session",client.exportSession().toJson())
            return result
        } catch(e: Exception) {
            if(requiresSession && e is CheryException && (e.kind=="authentication" || (e.kind=="http" && e.code=="401"))) {
                var cleared=true
                try { store.write("session",null) } catch(_: Exception) { cleared=false }
                client.clearSession()
                DiagnosticLog.current?.record("session.expired",JSONObject().put("credentials_cleared",cleared))
                throw SessionExpiredException(cleared)
            }
            try { store.write("session",client.exportSession().toJson()) } catch(_: Exception) { }
            throw e
        }
    }
    override fun accountTag(): String = AppUpdateProtocol.digest((client.exportSession().phone+if(loginChannel==CheryLoginChannel.MINI_PROGRAM)"|mini_program" else "").toByteArray())
    override fun restore(): Boolean {
        val session = store.read("session")?.let { Session.fromJson(it) } ?: return false
        client.importSession(session)
        return session.app.optString("accessToken").isNotEmpty()
    }
    override fun login(phone: String, secret: String, sms: Boolean) {
        if(loginChannel==CheryLoginChannel.MINI_PROGRAM) {
            val previous=client.exportSession()
            try {if(!sms)throw CheryException("unsupported");client.loginSms(phone,secret);store.write("session",client.exportSession().toJson())}
            catch(e: Exception) {client.importSession(previous);if(e is LoginRequestFailure)throw e.redacting(phone,secret);throw e}
            return
        }
        operation(requiresSession=false) {
        try { if (sms) client.loginSms(phone, secret) else client.login(phone, secret) }
        catch(e: LoginRequestFailure) { throw e.redacting(phone,secret) }
    }}
    override fun smsSlider(phone: String,slider: SliderSession) {try {client.sendSmsCodeWithSlider(phone,slider)} catch(e: LoginRequestFailure) {throw e.redacting(phone)}}
    override fun sms(phone: String, slider: JSONObject?) {try {client.sendSmsCode(phone, slider)} catch(e: LoginRequestFailure) {throw e.redacting(phone)}}
    override fun vehicles() = operation { client.vehicles().map {it.put("powertrain",VehiclePresentation.powertrain(it))} }
    override fun state(vin: String) = operation {
        val car=client.vehicles().singleOrNull {it.optString("vin")==vin} ?: error("车辆不属于当前账号")
        VehiclePresentation.snapshot(client.state(vin),car.optString("platform")).put("_healthProtocol",mapOf("0" to "ntsp","1" to "dtsp","2" to "stsp")[car.optString("platform")] ?: "ntsp")
    }
    fun permissions(vin: String) = operation { client.permissions(vin) }
    override fun location(vin: String): Pair<Double, Double> = mapLocation(vin).let {it.latitude to it.longitude}
    override fun mapLocation(vin: String): VehicleLocation = operation {
        val car=client.vehicles().singleOrNull {it.optString("vin")==vin} ?: error("车辆不属于当前账号")
        val body=when(car.optString("platform")) {
            "1","2" -> client.state(vin)
            "0" -> client.query("/asd/v1/vehicle/location",vin=vin) as? JSONObject ?: error("位置返回格式异常")
            else -> error("当前平台暂不支持位置查询")
        }
        VehicleLocation.parse(body,vin)
    }
    override fun submit(action: Action, vin: String, temperature: Int, minutes: Int) { operation {
        check(pending == null) { "请先查询原指令回执" }
        run {
            val car=client.vehicles().singleOrNull {it.optString("vin")==vin} ?: error("车辆不属于当前账号")
            VehiclePresentation.requireAction(action,car)
        }
        try {
            val ticket = when(action) {
                Action.LOCK -> client.lock(vin)
                Action.UNLOCK -> client.unlock(vin, true)
                Action.FIND -> client.submitUnverified("find_car", JSONObject().put("controlType",3), vin, true)
                Action.START -> client.startEngine(15, vin)
                Action.STOP -> client.stopEngine(vin, true)
                Action.CLOSE -> client.controlWindows("close", vin)
                Action.VENT -> client.controlWindows("vent", vin)
                Action.OPEN -> client.controlWindows("open", vin)
                Action.TAIL_OPEN -> client.controlTailgate("open", vin, true)
                Action.TAIL_CLOSE -> client.controlTailgate("close", vin, true)
                Action.AIR_ON -> {
                    require(temperature in 16..30 && minutes in 5..30)
                    client.submitUnverified("air", JSONObject().put("airControlType","1").put("temperature",temperature.toString()).put("times",minutes.toString()), vin, true)
                }
                Action.AIR_OFF -> client.submitUnverified("air", JSONObject().put("airControlType","0"), vin, true)
            }
            saveTicket(ticket)
        } catch(e: Exception) {
            if(e is STSPException || e is DTSPWakeupException || e is DTSPParameterException || (e is CheryException && (e.kind=="business" || (e.kind=="http" && e.code!="401" && (e.code.toIntOrNull() ?: 500)<500)))) clearTicket()
            throw e
        }
    }
    }
    override fun submitConfigured(control: ConfiguredControl,vin: String) {operation {
        check(pending==null) {"请先查询原指令回执"}
        val car=client.vehicles().singleOrNull {it.optString("vin")==vin} ?: error("车辆不属于当前账号")
        VehiclePresentation.configured(control,car)
        check(control.action!=ConfiguredControl.QQ_CHARGE_PAGE) {"预约入口不能发送车控"}
        check(StatefulControl.group(control.action)==null) {"状态开关须先核对车况再执行"}
        try {saveTicket(STSPFeatureOptions.feature(control.action)?.let {client.submitSTSPFeature(vin,it,STSPFeatureOptions.normalized(control.action,control.parameters))} ?: client.submitUnverified(control.action,control.parameters,vin,true))}
        catch(e: Exception) {if(e is STSPException || e is DTSPWakeupException || e is DTSPParameterException || (e is CheryException && (e.kind=="business" || (e.kind=="http" && e.code!="401" && (e.code.toIntOrNull() ?: 500)<500)))) clearTicket();throw e}
    }}
    override fun readData(key: String,vin: String,parameters: JSONObject): Any? = operation {
        require(parameters.toString().toByteArray().size<=65536 && !parameters.has("vin") && !parameters.has("seq"))
        val car=client.vehicles().singleOrNull {it.optString("vin")==vin} ?: error("车辆不属于当前账号")
        val platform=car.optString("platform")
        check(key in VehicleData.keys(platform)) {"当前平台不支持此数据查询"}
        if(platform=="1" && key in VehicleData.dtspTrips) {
            require(parameters.length()==0) {"DTSP 行程只读查询不接受额外参数"}
            when(key) {"driveState"->client.tripRecordState(vin);"driveLast"->client.lastTrip(vin);else->client.lastTripDetail(vin)}
        } else when(key) {"state"->{require(parameters.length()==0);client.state(vin)};"permissions"->{require(parameters.length()==0);client.permissions(vin)};else->{
            val path=VehicleData.paths[key] ?: error("不支持的数据类型")
            client.query(path,parameters,vin)
        }}
    }
    override fun receipt(wait: Boolean): CommandResult = operation {
        val ticket = pending ?: error("没有待确认指令")
        if(ticket.seq.isBlank()) throw PendingReceiptUnavailable()
        val result = if(wait) client.waitForCommand(ticket) else client.commandResult(ticket)
        DiagnosticLog.current?.record("command.receipt",JSONObject().put("vin",ticket.vin).put("seq",ticket.seq).put("status",result.status).put("message",result.message).put("reasons",result.reasons))
        if(result.status in listOf("success", "failed")) clearTicket()
        result
    }
    override fun dismissPending(expected: CommandTicket) {
        check(pending==expected) { "待确认指令已变化，请重新核对" }
        clearTicket()
        DiagnosticLog.current?.record("command.dismiss_local",JSONObject().put("seq",expected.seq))
    }
    override fun logout() { store.write("session", null); client.clearSession() }
    companion object {
        fun resultMessage(result: CommandResult): String = when(result.status) {
            "success" -> "车辆执行成功"
            "failed" -> "车辆执行失败"+result.message.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()+
                (if(result.reasons.length()>0) "；原因码：${result.reasons}" else "")
            else -> "未取得最终回执，请稍后查询；核实车辆状态后可处理旧记录"+result.message.takeIf {it.isNotBlank()}?.let {"；$it"}.orEmpty()
        }

        @Volatile private var instance: VehicleService? = null
        @Synchronized fun shared(context: Context): VehicleService = instance?.takeIf {it.loginChannel==CheryLoginSettings.channel(context)} ?: VehicleService(context.applicationContext).also { instance = it }
        fun decodeTicket(text: String): CommandTicket {
            val j = JSONObject(text)
            return CommandTicket(j.getString("vin"),j.getString("seq"),j.getString("action"),j.getBoolean("accepted"),j.optInt("platform",0))
        }
        fun message(e: Exception): String = if(e is STSPException) "STSP请求失败（${e.code.filter {it.isLetterOrDigit() || it=='_'}.take(32)}）："+LoginRequestFailure.sanitize(e.serverMessage).take(240) else if(e is QQLoginException) "QQ请求失败（${e.code.filter {it.isLetterOrDigit() || it=='_'}.take(32)}）："+LoginRequestFailure.sanitize(e.serverMessage) else if(e is SessionExpiredException) "登录已过期，请重新登录"+(if(e.credentialsCleared) "" else "；本机凭证清理失败，请解锁后重试") else if(e is STSPException || e is DTSPWakeupException) e.message!! else if(e is DTSPParameterException) "DTSP 参数被拒绝（401）："+LoginRequestFailure.sanitize(e.serverMessage).ifBlank {"请求参数格式不正确"} else if(e is io.github.cheryvehiclesdk.ZhiyunException) when(e.code) {"0843"->"需要设备短信验证，请获取设备验证码";"0406"->"登录已过期，请重新登录";else->when(e.kind) {"uncertain","unresolved","deadline"->"指令结果未确认，请查询原回执，切勿重发";else->"智云请求失败（${e.code.ifBlank {e.kind}}）"}} else if(e is IllegalStateException) e.message ?: "操作失败" else if(e is PendingReceiptUnavailable) e.message!! else if(e is CheryException) when(e.kind) {
            "authentication" -> "登录状态已失效，请重新登录"
            "transport" -> "网络连接失败，请检查网络"
            "uncertain", "timeout" -> "指令结果待确认，请查询原回执，切勿重复发送"
            "business" -> "服务端返回状态码 ${e.code}"
            "http" -> "服务端 HTTP ${e.code}"
            "unsupported" -> "当前车辆平台暂不支持"
            else -> "服务端返回格式异常"
        } else if(e is IllegalArgumentException) "输入参数或服务端数据格式有误" else "操作失败，请重试；若有待确认指令，请先查询回执"
    }
}
