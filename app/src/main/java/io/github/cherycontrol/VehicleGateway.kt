package io.github.cherycontrol
import android.content.Context
import io.github.cheryvehiclesdk.CommandTicket
import io.github.cheryvehiclesdk.CommandResult
import org.json.JSONObject

interface VehicleGateway {
 val pending: CommandTicket?
 fun restore(): Boolean
 fun accountTag(): String
 fun login(phone: String,secret: String,sms: Boolean)
 fun imageChallenge(phone: String): String {error("当前服务没有图片验证码") }
 fun unbindLocalVehicle(vin: String) {error("当前服务不支持移除本地绑定") }
 fun bindAuthorizedVehicle(vin: String) {error("当前服务不支持手动绑定") }
 fun submitChargePlan(vin: String,plan: QQChargePlan) {error("当前服务不支持预约充电") }
 fun smsSlider(phone: String,slider: io.github.cheryvehiclesdk.SliderSession) {error("当前服务不支持滑块验证")}
 fun sms(phone: String,slider: JSONObject?)
 fun sendDeviceCode(phone: String) {error("当前服务不支持设备验证")}
 fun verifyDevice(phone: String,code: String) {error("当前服务不支持设备验证")}
 fun vehicles(): List<JSONObject>
 fun state(vin: String): JSONObject
 fun location(vin: String): Pair<Double,Double>
 fun mapLocation(vin: String): VehicleLocation {val p=location(vin);return VehicleLocation(p.first,p.second)}
 fun submit(action: Action,vin: String,temperature: Int,minutes: Int)
 fun submitConfigured(control: ConfiguredControl,vin: String) {error("此服务暂不支持自定义操作")}
 fun readData(key: String,vin: String,parameters: JSONObject=JSONObject()): Any? {require(parameters.length()==0);if(key=="state") return state(vin);error("当前平台不支持此数据")}
 fun receipt(wait: Boolean): CommandResult
 fun dismissPending(expected: CommandTicket)
 fun logout()
}
object VehicleProviders {
 fun active(c: Context)=c.getSharedPreferences("preferences",Context.MODE_PRIVATE).getString("vehicleProvider","chery").let {if(it in setOf("chery","zhiyun","qq")) it!! else "chery"}
 fun title(provider: String)=when(provider) {"zhiyun"->"智云互联";"qq"->"奇瑞QQ";else->"奇瑞汽车"}
 fun service(c: Context,provider: String=active(c)): VehicleGateway=when(provider) {"zhiyun"->ZhiyunVehicleService.shared(c);"qq"->QQVehicleService.shared(c);else->VehicleService.shared(c)}
}
