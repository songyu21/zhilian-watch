package io.github.cherycontrol

import io.github.cheryvehiclesdk.HTTPResponse
import io.github.cheryvehiclesdk.HTTPTransport
import org.json.JSONObject
import java.net.URI

/** Only login failures retain bounded, sanitized server explanations; no request bodies are logged. */
class LoginRequestFailure(val stage: String,val httpStatus: Int,val businessCode: String, explanation: String):
    IllegalStateException("$stage\n${sanitize(explanation)}\nHTTP $httpStatus" + if(businessCode.isBlank()) "" else " · 业务码 ${businessCode.filter {it.isLetterOrDigit() || it == '_'}.take(32)}") {
    val serverMessage = sanitize(explanation)
    fun redacting(vararg values: String): LoginRequestFailure {
        var safe = serverMessage
        values.filter {it.isNotBlank()}.sortedByDescending {it.length}.forEach {safe = safe.replace(it,"[已隐藏]")}
        return LoginRequestFailure(stage,httpStatus,businessCode,safe)
    }
    companion object {
        fun sanitize(text: String): String = text
            .replace(Regex("(?i)(password|access_token|refresh_token|authorization|token)\\s*[:=]\\s*[^\\s,;]+"),"$1=[已隐藏]")
            .replace(Regex("(?<![0-9])1[0-9]{10}(?![0-9])"),"[手机号已隐藏]")
            .replace(Regex("(验证码|校验码)\\s*[:：=]?\\s*[0-9]{4,8}"),"$1[已隐藏]")
            .replace(Regex("[A-Za-z0-9_+=/.-]{48,}"),"[已隐藏]")
            .filter {!it.isISOControl() || it == '\n'}.take(280)
    }
}
class LoginDiagnosticsTransport(private val base: HTTPTransport): HTTPTransport {
    override fun request(method: String,url: String,headers: Map<String,String>,body: String?,timeoutMillis: Int): HTTPResponse {
        val response = base.request(method,url,headers,body,timeoutMillis)
        val stage = when(URI(url).path) {
            "/api/v1/common/secret" -> "获取密码加密参数失败"
            "/api/v1/uaa/mobile/token/secret/app" -> "密码登录失败"
            "/api/v1/common/mobile/sms" -> "获取短信验证码失败"
            "/api/v1/uaa/mobile/mobile-code-login" -> "验证码登录失败"
            else -> return response
        }
        val json = runCatching {JSONObject(response.body)}.getOrNull()
        val code = json?.let {if(!it.isNull("status")) it.optString("status") else it.optString("code")} ?: ""
        if(response.status in 200..299 && (code.isBlank() || code == "200")) return response
        val explanation = listOf("message","msg","error_description","description").mapNotNull {json?.opt(it) as? String}.firstOrNull {it.isNotBlank()} ?: "服务端未提供具体说明"
        throw LoginRequestFailure(stage,response.status,code,explanation)
    }
}
