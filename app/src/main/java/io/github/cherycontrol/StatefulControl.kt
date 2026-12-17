package io.github.cherycontrol

import org.json.JSONObject

/** Shared presentation and explicit, bounded resolution. Unknown state never becomes a command. */
object StatefulControl {
 val titles=linkedMapOf("LOCK" to "车锁","AIR" to "空调","ENGINE" to "发动机","WINDOW" to "车窗")
 val configured=titles.mapKeys {"toggle:"+it.key}.mapValues {it.value+"开关（按车况切换）"}
 fun group(code: String)=code.removePrefix("toggle:").takeIf {code.startsWith("toggle:") && it in titles}
 fun state(group: String,s: JSONObject)=when(group) {
  "LOCK"->when(s.optString("doorLock")) {"0"->"已锁车";"1"->"已解锁";else->"状态未知"}
  "AIR"->when(s.optString("airState")) {"0"->"已开启";"1"->"已关闭";else->"状态未知"}
  "ENGINE"->when(s.optString("engineState")) {"0"->"已停止";"1"->"运行中";else->"状态未知"}
  "WINDOW"->VehicleWindows.summary(s) ?: "状态未知"
  else->"状态未知"
 }
 fun hint(group: String,s: JSONObject)=WidgetToggle.next(group,s)?.let {"点按"+WidgetToggle.label(it)} ?: "点按刷新车况"
 fun resolve(group: String,shown: JSONObject,fresh: JSONObject): Action? {
  require(group in titles)
  val expected=WidgetToggle.next(group,shown) ?: return null
  return expected.takeIf {WidgetToggle.next(group,fresh)==it}
 }
 fun convert(c: ConfiguredControl,group: String): ConfiguredControl {
  require(group in titles && c.parameters.length()==0)
  require(StatefulControl.group(c.action)==group || ConfiguredControl.basics[c.action]?.let(WidgetToggle::group)==group)
  val defaultTitles=Action.values().filter {WidgetToggle.group(it)==group}.map {it.title}+configured.getValue("toggle:$group")
  return c.copy(action="toggle:$group",title=if(c.title in defaultTitles) titles.getValue(group) else c.title)
 }
 /** Only merge parameter-free basic pairs. Catalog controls and custom parameters remain intact. */
 fun merge(items: List<ConfiguredControl>,allows: (String)->Boolean={true}): List<ConfiguredControl> {
  fun candidateGroup(c: ConfiguredControl)=if(c.parameters.length()!=0) null else group(c.action) ?: ConfiguredControl.basics[c.action]?.let(WidgetToggle::group)
  val candidates=titles.keys.filter {g->allows("toggle:"+g) && run {val members=items.filter {candidateGroup(it)==g};members.mapNotNull {ConfiguredControl.basics[it.action]}.distinct().size==2 || (members.any {group(it.action)==g} && members.size>1)}}
  val done=mutableSetOf<String>()
  return items.mapNotNull {c->val g=candidateGroup(c);if(g !in candidates || c.parameters.length()!=0) c else if(done.add(g!!)) convert(c,g) else null}
 }
}
