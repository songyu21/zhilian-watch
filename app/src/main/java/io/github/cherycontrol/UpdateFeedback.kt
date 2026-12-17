package io.github.cherycontrol

/** Only local, enumerated messages reach the update UI; never reflect URLs or server bodies. */
enum class UpdateIssue(val description: String) {
 SIZE("下载文件大小与更新记录不一致，请重新检查更新后下载。"),
 HASH("下载文件 SHA-256 与更新记录不一致，请重新检查更新后下载。"),
 INSTALLED_SIGNATURE("当前安装版本的签名与原发布证书不一致，无法覆盖更新。请确认当前版本的安装来源。"),
 DOWNLOADED_SIGNATURE("下载包的签名与原发布证书不一致，已拒绝安装。请重新下载。"),
 SIGNATURE_UNREADABLE("无法读取安装包签名，已停止安装。请重新下载；仍失败请反馈手机型号和系统版本。"),
 APK_UNREADABLE("系统无法解析更新 APK，已停止安装。请重新下载；仍失败请反馈手机型号和系统版本。"),
 APK_METADATA("系统未返回完整 APK 信息，已停止安装。请反馈手机型号和系统版本。"),
 PACKAGE("下载包的应用包名不匹配，已拒绝安装。"),
 VERSION("下载包内的版本或构建号与更新记录不匹配，请重新检查更新。"),
 DEBUG_PACKAGE("下载包是调试版，已拒绝作为正式更新安装。"),
 HTTP("更新服务返回异常状态，请稍后重新检查更新。"),
 ENCODING("下载响应的编码不符合校验要求，已停止下载。请更换网络后重试。"),
 TIMEOUT("下载超时，请检查网络后重新下载。")
}
class UpdateValidationException(val issue: UpdateIssue): IllegalArgumentException(issue.description)
enum class UpdateStage(val label: String) { CHECK("检查更新"),DOWNLOAD("下载更新"),INSTALL("安装前复核") }
object UpdateFeedback {
 fun message(error: Exception,stage: UpdateStage): String {
  if(error is java.util.concurrent.CancellationException) return "已取消"
  val detail=when(error) {
   is UpdateValidationException->error.issue.description
   is javax.net.ssl.SSLException->"无法建立安全网络连接，请检查系统时间或更换网络后重试。此提示不是 APK 签名错误。"
   is java.io.IOException->"网络连接或文件读写失败，请检查网络和可用存储后重试。"
   else->when(stage) {UpdateStage.CHECK->"更新信息未通过格式校验，请稍后重试。";else->"更新未完成，已停止安装。请重新检查更新后下载。"}
  }
  return stage.label+"失败："+detail
 }
}
