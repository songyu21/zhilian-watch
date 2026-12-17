package io.github.cherycontrol
import org.json.JSONObject

/** Resolves an explicit next action. Unknown values never default to a physical command. */
object WidgetToggle {
 val pairs=setOf(Action.LOCK,Action.UNLOCK,Action.AIR_ON,Action.AIR_OFF,Action.START,Action.STOP)
 fun next(group: String,state: JSONObject): Action?=when(group) {
  "LOCK"->when(state.optString("doorLock")) {"0"->Action.UNLOCK;"1"->Action.LOCK;else->null}
  "AIR"->when(state.optString("airState")) {"0"->Action.AIR_OFF;"1"->Action.AIR_ON;else->null}
  "ENGINE"->when(state.optString("engineState")) {"0"->Action.START;"1"->Action.STOP;else->null}
  "WINDOW"->when(VehicleWindows.summary(state)) {"已关闭"->Action.OPEN;"未关闭","已打开","通风中","部分开启"->Action.CLOSE;else->null}
  else->null
 }
 fun group(action: Action)=when(action) {Action.LOCK,Action.UNLOCK->"LOCK";Action.AIR_ON,Action.AIR_OFF->"AIR";Action.START,Action.STOP->"ENGINE";Action.OPEN,Action.CLOSE->"WINDOW";else->""}
 fun label(action: Action)=when(action) {Action.LOCK->"锁车";Action.UNLOCK->"解锁";Action.AIR_ON->"开空调";Action.AIR_OFF->"关空调";Action.START->"启动";Action.STOP->"熄火";else->action.title}
}
