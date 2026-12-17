package io.github.cherycontrol

import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import java.net.URL
import java.util.Locale
import org.json.JSONTokener

/** Independent read-only calculator; no vehicle account credentials are attached. */
object EngineeringPassword {
 const val GUIDE="https://drive-smart.app/calculators#calculator-guide"
 val versions=linkedMapOf("V1" to "1","V2" to "2","V3" to "3","V3.1" to "31")
 data class Input(val vin: String,val random: String,val version: String)
 fun input(vin: String,random: String,version: String): Input {
  val id=vin.trim().uppercase(Locale.ROOT);val rand=random.trim()
  require(Regex("[A-HJ-NPR-Z0-9]{17}").matches(id)) {"请输入17位有效 VIN"}
  require(Regex("[0-9]{1,16}").matches(rand)) {"请输入屏幕上的数字随机码（最多16位）"}
  require(version in versions.values) {"请选择支持的版本"}
  return Input(id,rand,version)
 }
 fun url(input: Input): String {
  val checked=EngineeringPassword.input(input.vin,input.random,input.version)
  return "https://api.jaecoo-apps.store/pass?"+linkedMapOf("id" to checked.vin,"rand" to checked.random,"version" to checked.version).entries.joinToString("&") {URLEncoder.encode(it.key,"UTF-8")+"="+URLEncoder.encode(it.value,"UTF-8")}
 }
 val headers=mapOf("accept" to "text/plain, application/json","accept-language" to "zh-CN,zh;q=0.9","origin" to "https://drive-smart.app","referer" to "https://drive-smart.app/",
  "priority" to "u=1, i","sec-ch-ua" to "\"Chromium\";v=\"158\", \"Not.A/Brand\";v=\"24\", \"Google Chrome\";v=\"158\"",
  "sec-ch-ua-mobile" to "?1","sec-ch-ua-platform" to "\"Android\"","sec-fetch-dest" to "empty","sec-fetch-mode" to "cors","sec-fetch-site" to "cross-site",
  "user-agent" to "Mozilla/5.0 (Linux; Android 16; Pixel 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Mobile Safari/537.36")
 fun decode(status: Int,body: String): String {
  check(status in 200..299) {"计算服务返回 HTTP $status，请稍后重试"}
  val text=body.trim()
  check(text.isNotEmpty() && text.length<=256) {"计算服务未返回有效密码"}
  val password=if(text.startsWith('"')) runCatching {JSONTokener(text).nextValue() as? String}.getOrNull() ?: "" else text
  check(Regex("[A-Za-z0-9!@#$%^&*()_+=.:~/-]{1,128}").matches(password) && password.lowercase(Locale.ROOT) !in setOf("null","false","true","error","undefined","failed")) {"计算服务返回格式异常，请核对信息后重试"}
  return password
 }
 fun fetch(input: Input): String {
  val c=URL(url(input)).openConnection() as HttpsURLConnection
  try {
   c.requestMethod="GET";c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=15000;c.readTimeout=20000
   headers.forEach {(k,v)->c.setRequestProperty(k,v)}
   val status=c.responseCode
   check(status in 200..299) {"计算服务返回 HTTP $status，请稍后重试"}
   val bytes=c.inputStream.use {stream->val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(1024);while(true) {val n=stream.read(buffer);if(n<0)break;check(out.size()+n<=4096) {"计算服务返回内容过大"};out.write(buffer,0,n)};out.toByteArray()}
   return decode(status,bytes.toString(Charsets.UTF_8))
  } finally {c.disconnect()}
 }
}
