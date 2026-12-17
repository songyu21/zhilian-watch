package io.github.cherycontrol

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

object DiagnosticRedactor {
    private fun normalize(key: String)=key.lowercase().filter { it.isLetterOrDigit() }
    private fun sensitive(key: String): Boolean {
        val n=normalize(key)
        return n in setOf("globalid","loginname","validatecode","telephone","iv","sign","key","lat","lon","lng","hostname","iccid","imei","imsi","blemac","mac","macaddress","sn","serialnumber","licensenum","licenseplate","platenumber","owner") ||
            listOf("token","password","passwd","secret","authorization","cookie","signature","deviceid","devicecode","userid","username","mobile","phone","latitude","longitude","location","coordinate","address","email","verification","verifycode","slideverify","captcha","smscode","passcode","otp","idcard","certno","realname","ownername","nickname","random","encryptparam","ciphertext").any { n.contains(it) }
    }
    private fun pii(value: String)=value.replace(Regex("(?<![A-Za-z0-9])[A-HJ-NPR-Z0-9]{13}([A-HJ-NPR-Z0-9]{4})(?![A-Za-z0-9])"),"[VIN…$1]")
        .replace(Regex("(?<![0-9])1[0-9]{10}(?![0-9])"),"[PHONE]")
    fun clean(value: Any?,key: String="",depth: Int=0): Any {
        if(depth>30) return "[DEPTH LIMIT]"
        if(sensitive(key)) return "[REDACTED]"
        when(value) {
            null,JSONObject.NULL -> return JSONObject.NULL
            is JSONObject -> return JSONObject().apply { value.keys().forEach { k -> put(k,clean(value.get(k),k,depth+1)) } }
            is JSONArray -> return JSONArray().apply { for(i in 0 until value.length()) put(clean(value.get(i),key,depth+1)) }
            !is String -> return value
        }
        val text=value as String
        if(text in setOf("[REDACTED]","[PHONE]","[DEPTH LIMIT]") || text.startsWith("[VIN…") || text.startsWith("[BODY ")) return text
        val json=try { JSONTokener(text).nextValue() } catch(_: Exception) { null }
        if(json is JSONObject || json is JSONArray) return clean(json,"",depth+1)
        val n=normalize(key)
        if(n in setOf("vin","framevin","vehiclevin")) return if(text.contains("[VIN…")) text else if(text.length==17) "[VIN…${text.takeLast(4)}]" else "[REDACTED]"
        if(n=="wirebody") return "[BODY ${text.toByteArray().size} bytes]"
        try {
            val uri=URI(text)
            if(uri.scheme in listOf("https","http") && uri.host!=null) {
                val base=URI(uri.scheme,null,uri.host,uri.port,pii(uri.path ?: ""),null,null).toASCIIString()
                val query=uri.rawQuery?.split('&')?.joinToString("&") { pair ->
                    val parts=pair.split('=',limit=2); val name=URLDecoder.decode(parts[0],"UTF-8")
                    val v=clean(URLDecoder.decode(parts.getOrElse(1){""},"UTF-8"),name,depth+1)
                    URLEncoder.encode(name,"UTF-8")+"="+URLEncoder.encode(v.toString(),"UTF-8")
                }
                return base+(query?.let { "?$it" } ?: "")
            }
        } catch(_: Exception) { }
        if(n in setOf("id","requestid","nonce") && Regex("(?:[a-fA-F0-9]{32}|[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12})").matches(text)) return text
        if(n=="appid" && Regex("[0-9]{12,24}").matches(text)) return text
        if(n=="seq") return pii(text)
        return pii(text).replace(Regex("(?i)(Bearer\\s+)[^\\s,;]+"),"$1[REDACTED]")
            .replace(Regex("(?i)(token|password|secret|验证码|verificationCode)\\s*[:=：]?\\s*[^\\s,;，。]+"),"$1=[REDACTED]")
            .replace(Regex("[A-Za-z0-9_+/=-]{24,}"),"[REDACTED]")
    }
}

/** Local bounded JSONL; no uploader. Capture and export redaction are independent. */
class DiagnosticLog(private val directory: File,private val enabled: ()->Boolean,private val redacts: ()->Boolean,private val limit: Long=2000000) {
    val isEnabled get()=enabled()
    val isRedacted get()=redacts()
    private fun file(i: Int)=File(directory,"events-$i.jsonl")
    @Synchronized fun record(event: String,data: JSONObject=JSONObject()) {
        if(!isEnabled) return
        try {
            directory.mkdirs()
            val entry=JSONObject().put("time",java.time.Instant.now().toString()).put("event",event).put("redacted_at_capture",isRedacted)
                .put("data",if(isRedacted) DiagnosticRedactor.clean(data) else data)
            var bytes=(entry.toString()+"\n").toByteArray()
            if(bytes.size>128000) bytes=(JSONObject().put("event",event).put("omitted","record exceeds 128 KB").put("original_bytes",bytes.size).toString()+"\n").toByteArray()
            if(file(0).length()+bytes.size>limit) {
                file(2).delete()
                for(i in 1 downTo 0) if(file(i).exists()) check(file(i).renameTo(file(i+1)))
            }
            file(0).appendBytes(bytes); privateFile(file(0))
        } catch(_: Exception) { /* Diagnostics must never change request or command behavior. */ }
    }
    @Synchronized fun clear() { for(i in 0..2) if(file(i).exists()) check(file(i).delete()) }
    @Synchronized fun status(): String="本机日志 ${(0..2).sumOf { file(it).length() }/1024} KiB · 最多约 6 MB"
    @Synchronized fun export(destination: File,redacted: Boolean) {
        destination.outputStream().bufferedWriter().use { output ->
            output.appendLine(JSONObject().put("format",1).put("export_redacted",redacted).put("note","先前已脱敏字段无法恢复；二进制及大记录仅保留摘要").toString())
            for(i in 2 downTo 0) if(file(i).exists()) file(i).bufferedReader().useLines { lines -> lines.forEach { line ->
                val json=try { JSONObject(line) } catch(_: Exception) { null }
                if(json!=null) output.appendLine((if(redacted) DiagnosticRedactor.clean(json) else json).toString())
            } }
        }
        privateFile(destination)
    }
    companion object {
        @Volatile var current: DiagnosticLog?=null; private set
        @Synchronized fun initialize(context: Context) {
            if(current!=null) return
            val app=context.applicationContext; val prefs=app.getSharedPreferences("diagnostics",Context.MODE_PRIVATE)
            current=DiagnosticLog(File(app.noBackupFilesDir,"diagnostics"),{prefs.getBoolean("enabled",false)},{prefs.getBoolean("redacts",true)})
        }
        private fun privateFile(file: File) { file.setReadable(false,false);file.setWritable(false,false);file.setReadable(true,true);file.setWritable(true,true) }
    }
}
