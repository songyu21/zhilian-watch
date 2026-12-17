package io.github.cherycontrol
import io.github.cheryvehiclesdk.CheryException
import io.github.cheryvehiclesdk.ZhiyunException
object SmsFailurePolicy {
 enum class Outcome {RATE_LIMITED,REJECTED,UNCERTAIN}
 private fun rateLimited(e:LoginRequestFailure)=e.httpStatus==429 || e.businessCode=="429" || listOf("频繁","次数过多","次数上限","发送上限","too many","rate limit").any {e.serverMessage.lowercase().contains(it)}
 fun requiresSlider(e:Exception):Boolean {
  if(e !is LoginRequestFailure || e.stage!="获取短信验证码失败" || e.httpStatus !in setOf(200,400,403,422) || (e.httpStatus==200 && (e.businessCode.isBlank() || e.businessCode=="200")) || rateLimited(e))return false
  val message=e.serverMessage.lowercase()
  return listOf("滑块","滑动验证","滑动校验","滑动验证码","图形验证码","人机验证","captcha","slideverify").any {message.contains(it)} && listOf("需要","请","失败","未通过","无效","未完成","为空","不能为空","缺少","未验证","required","missing","invalid","failed","empty").any {message.contains(it)}
 }
 fun outcome(e: Exception)=when {
  e is io.github.cheryvehiclesdk.QQLoginException->if(e.code=="429") Outcome.RATE_LIMITED else Outcome.REJECTED
  e is LoginRequestFailure && rateLimited(e)->Outcome.RATE_LIMITED
  e is LoginRequestFailure && e.httpStatus in 200..299 && e.businessCode.isNotBlank()->Outcome.REJECTED
  e is LoginRequestFailure && e.httpStatus in 400..499->Outcome.REJECTED
  e is ZhiyunException && e.kind=="http" && e.code=="429"->Outcome.RATE_LIMITED
  e is ZhiyunException && e.kind=="service"->if(e.code=="0830") Outcome.RATE_LIMITED else Outcome.REJECTED
  e is CheryException && e.code=="429" && e.kind in listOf("business","http")->Outcome.RATE_LIMITED
  e is CheryException && e.kind=="business"->Outcome.REJECTED
  e is CheryException && e.kind=="http" && (e.code.toIntOrNull() ?: 500)<500->Outcome.REJECTED
  e is IllegalArgumentException->Outcome.REJECTED
  else->Outcome.UNCERTAIN
 }
 const val limitHint="服务端限制了验证码获取，请稍后手动重试。倒计时结束不代表服务端限制已解除。"
}
