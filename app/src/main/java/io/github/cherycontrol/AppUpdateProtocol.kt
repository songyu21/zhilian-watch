package io.github.cherycontrol

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.io.File

data class UpdateOffer(val id: Long,val build: Long,val version: String,val notes: String,val artifactID: Long,val size: Long,val sha256: String,val url: String)

data class UpdatePackageIdentity(val name: String,val build: Long,val version: String?,val certificates: Set<String>,val debuggable: Boolean)

/** Android-only policy; shares the project endpoint, never accepts the iOS artifact tuple. */
object AppUpdateProtocol {
    const val PACKAGE_NAME="cn.wfsever.cherycontrol"
    const val ORIGIN="https://deploy.wfsever.cn"
    const val MAX_BYTES=262144000L
    const val MAX_METADATA=262144
    const val RELEASE_CERT="7baf0598f5436fc71dfb31109b7eb2d598c53352b39f94ee41240851cf4c7fd5"
    fun checkURL(build: Long): String {
        require(build>0)
        return "$ORIGIN/api/update/cherry-car?build=$build&platform=android&arch=universal&package_type=installer&channel=stable&component=main&asset_key=main"
    }
    private fun integer(j: JSONObject,key: String): Long {
        val v=j.get(key); require(v is Int || v is Long)
        return (v as Number).toLong()
    }
    private fun positive(j: JSONObject,key: String)=integer(j,key).also { require(it>0) }
    private fun string(j: JSONObject,key: String): String = (j.get(key) as? String) ?: error("更新字段格式异常")
    fun decode(bytes: ByteArray,currentBuild: Long): UpdateOffer? {
        require(currentBuild>0 && bytes.isNotEmpty() && bytes.size<=MAX_METADATA)
        val root=JSONObject(String(bytes,Charsets.UTF_8)); require(integer(root,"code")==200L)
        val data=root.getJSONObject("data")
        require(data.has("release") && data.has("artifact"))
        val available=data.get("update_available") as? Boolean ?: error("更新标识格式异常")
        if(!available) { require(data.isNull("release") && data.isNull("artifact")); return null }
        val r=data.getJSONObject("release"); val a=data.getJSONObject("artifact")
        val id=positive(r,"id"); val build=positive(r,"build_number")
        require(integer(r,"project_id")==10L && string(r,"channel")=="stable" && string(r,"status")=="published")
        val version=string(r,"version"); val notes=string(r,"notes")
        require(version.isNotBlank() && version.length<=64 && version.none { it.isISOControl() } && notes.length<=20000)
        require(string(a,"platform")=="android" && string(a,"arch")=="universal" && string(a,"package_type")=="installer")
        for(key in listOf("component","asset_key")) require(!a.has(key) || a.isNull(key) || string(a,key)=="main")
        val artifact=positive(a,"id"); require(positive(a,"release_id")==id)
        val filename=string(a,"filename")
        require(filename.length in 5..255 && filename.endsWith(".apk",true) && filename==filename.trim() && filename.none { it=='/' || it=='\\' || it.isISOControl() })
        val size=positive(a,"size"); require(size<=MAX_BYTES)
        val digest=string(a,"sha256"); require(Regex("[a-fA-F0-9]{64}").matches(digest))
        val raw=if(!a.has("download_url") || a.isNull("download_url")) "/api/download/$artifact" else string(a,"download_url")
        val url=downloadURL(raw,artifact)
        if(build<=currentBuild) return null
        return UpdateOffer(id,build,version,notes,artifact,size,digest.lowercase(),url)
    }
    fun downloadURL(raw: String,id: Long): String {
        require(id>0 && raw.length<=1024 && raw.none { it.isWhitespace() || it.isISOControl() })
        val uri=URI(raw)
        require(uri.rawQuery==null && uri.rawFragment==null && uri.rawUserInfo==null && uri.rawPath=="/api/download/$id")
        if(uri.isAbsolute) require(uri.scheme=="https" && uri.host=="deploy.wfsever.cn" && uri.port in listOf(-1,443))
        else require(uri.rawAuthority==null && raw.startsWith("/api/download/"))
        return "$ORIGIN/api/download/$id"
    }
    fun digest(bytes: ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun verifyIdentity(installed: UpdatePackageIdentity,candidate: UpdatePackageIdentity,offer: UpdateOffer) {
        if(candidate.name!=installed.name || candidate.name!=PACKAGE_NAME) throw UpdateValidationException(UpdateIssue.PACKAGE)
        if(candidate.build!=offer.build || candidate.build<=installed.build || candidate.version!=offer.version) throw UpdateValidationException(UpdateIssue.VERSION)
        val expected=setOf(RELEASE_CERT)
        if(installed.certificates!=expected) throw UpdateValidationException(UpdateIssue.INSTALLED_SIGNATURE)
        if(candidate.certificates!=expected) throw UpdateValidationException(UpdateIssue.DOWNLOADED_SIGNATURE)
        if(candidate.debuggable) throw UpdateValidationException(UpdateIssue.DEBUG_PACKAGE)
    }
    fun verifyFile(file: File,offer: UpdateOffer) {
        if(file.length()!=offer.size || file.length() !in 1..MAX_BYTES) throw UpdateValidationException(UpdateIssue.SIZE)
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer=ByteArray(65536); while(true) { val n=input.read(buffer); if(n<0) break; digest.update(buffer,0,n) } }
        val actual=digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        if(actual!=offer.sha256) throw UpdateValidationException(UpdateIssue.HASH)
    }
}
