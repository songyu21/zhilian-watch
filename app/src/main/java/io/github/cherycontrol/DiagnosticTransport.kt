package io.github.cherycontrol

import io.github.cheryvehiclesdk.*
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.net.URLDecoder
import java.util.UUID
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class DiagnosticTransport(private val base: HTTPTransport,config: Config): HTTPTransport {
    private val key=Base64.getDecoder().decode(config.get("app_body_key_base64"))
    private fun decoded(text: String?): Any {
        if(text==null) return JSONObject.NULL
        if(text.toByteArray().size>128000) return JSONObject().put("omitted_bytes",text.toByteArray().size)
        try { val json=JSONTokener(text).nextValue(); if(json is JSONObject || json is org.json.JSONArray) return json } catch(_: Exception) { }
        try {
            val bytes=Base64.getDecoder().decode(text.replace('-','+'))
            if(bytes.size>16) {
                val cipher=Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),IvParameterSpec(bytes.copyOfRange(0,16)))
                val plain=String(cipher.doFinal(bytes.copyOfRange(16,bytes.size)),Charsets.UTF_8)
                try { val json=JSONTokener(plain).nextValue(); if(json is JSONObject || json is org.json.JSONArray) return json } catch(_: Exception) { }
                return JSONObject().apply { plain.split('&').forEach { pair -> val p=pair.split('=',limit=2);put(p[0],p.getOrElse(1){""}) } }
            }
        } catch(_: Exception) { }
        return if(DiagnosticLog.current?.isRedacted!=false) JSONObject().put("opaque_bytes",text.toByteArray().size) else text
    }
    override fun request(method: String,url: String,headers: Map<String,String>,body: String?,timeoutMillis: Int): HTTPResponse {
        // Slider proofs must never enter diagnostics, even when capture redaction is disabled.
        if(URI(url).path=="/api/v1/common/mobile/sms") return base.request(method,url,headers,body,timeoutMillis)
        val log=DiagnosticLog.current
        if(log?.isEnabled!=true) return base.request(method,url,headers,body,timeoutMillis)
        val id=UUID.randomUUID().toString(); val start=System.nanoTime()
        try {
            val uri=URI(url);val query=JSONObject()
            uri.rawQuery?.split('&')?.forEach { pair -> val p=pair.split('=',limit=2);val name=URLDecoder.decode(p[0],"UTF-8");val v=URLDecoder.decode(p.getOrElse(1){""},"UTF-8");query.put(if(name=="encryptParam") "decoded_query" else name,if(name=="encryptParam") decoded(v) else v) }
            log.record("http.request",JSONObject().put("id",id).put("method",method).put("url",url).put("query",query).put("headers",JSONObject(headers)).put("body",decoded(body)).put("wire_body",body ?: ""))
        } catch(_: Exception) { }
        try {
            val response=base.request(method,url,headers,body,timeoutMillis)
            log.record("http.response",JSONObject().put("id",id).put("status",response.status).put("headers",JSONObject(response.headers)).put("duration_ms",(System.nanoTime()-start)/1000000).put("body",decoded(response.body)))
            return response
        } catch(e: Exception) {
            log.record("http.error",JSONObject().put("id",id).put("kind",e.javaClass.simpleName).put("duration_ms",(System.nanoTime()-start)/1000000));throw e
        }
    }
}
