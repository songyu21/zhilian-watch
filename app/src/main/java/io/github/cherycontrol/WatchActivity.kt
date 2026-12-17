package io.github.cherycontrol

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.*
import cn.wfsever.chery.blekey.CheryBleKeyClient
import io.github.cheryvehiclesdk.SliderSession
import io.github.cheryvehiclesdk.energy
import org.json.JSONObject

/** Compact native round-screen UI. Commands always use the shared durable journal. */
class WatchActivity : Activity() {
    private enum class Page { HOME, CONTROL, MORE, CLIMATE, CONFIRM, RECEIPT, CARS, LOGIN, LOGOUT, BLE }
    private var page = Page.HOME
    private var returnPage = Page.CONTROL
    private var service: VehicleGateway? = null
    private var demo = false
    private var loggedIn = false
    private var busy = false
    private var cars = emptyList<JSONObject>()
    private var selected: JSONObject? = null
    private var state = JSONObject()
    private var error: String? = null
    private var notice = ""
    private var receiptTitle = "待确认"
    private var receiptDetail = ""
    private var receiptSuccess = false
    private var command: Action? = null
    private var commandVIN: String? = null
    private var commandCar = ""
    private var temperature = 24
    private var draftPhone = ""
    private var draftSecret = ""
    private var loginMode = "sms"
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var cooldownButton: TextView? = null
    private var sliderSession: SliderSession? = null
    private var sliderServer: SliderLanServer? = null
    private var sliderAddress = ""
    private var ble: WatchBle? = null
    private var bleState = "未准备"
    private var bleDetail = ""
    private var blePermCallback: (() -> Unit)? = null
    private val blePermRequest = 4201
    private val sliderSource = SliderLanServer.SOURCE_URL
    private val cooldownTick = object: Runnable {
        override fun run() {
            cooldownButton?.let {v ->
                val remaining = cooldown.remainingSeconds()
                v.text = if(remaining > 0) "${remaining}秒" else "获取"
                v.isEnabled = remaining == 0 && !busy
                v.alpha = if(v.isEnabled) 1f else .35f
            }
            handler.postDelayed(this,1000)
        }
    }
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private var scroll: ScrollView? = null
    private var scrollPage: Page? = null
    private var savedScroll = 0
    private val prefs by lazy { getSharedPreferences("watch", MODE_PRIVATE) }
    private val cooldown by lazy { SmsCooldown({prefs.getLong("smsUntil",0)}, {check(prefs.edit().putLong("smsUntil",it).commit()) {"验证码冷却保存失败"}}) }
    private val bg = Color.rgb(8,13,16)
    private val card = Color.rgb(24,34,38)
    private val mint = Color.rgb(125,233,205)
    private val white = Color.rgb(239,245,245)
    private val muted = Color.rgb(156,174,180)
    private val amber = Color.rgb(255,198,119)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handler.postDelayed(cooldownTick,1000)
        if(android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {navigateBack()}
        demo = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 && intent.getBooleanExtra("demo",false)
        work {
            service = if(demo) Class.forName("io.github.cherycontrol.WatchDemoGateway").getDeclaredConstructor().newInstance() as VehicleGateway else VehicleProviders.service(applicationContext)
            loggedIn = gateway().restore()
            if(loggedIn) loadCars() else page = Page.LOGIN
        }
    }
    private fun gateway() = service ?: error("服务尚未就绪，请重新打开应用")
    private fun work(task: () -> Unit) {
        if(busy) return
        busy = true; error = null; draw()
        VehicleExecution.executor.execute {
            try {task()} catch(e: Exception) {
                error = VehicleService.message(e)
                if(page == Page.RECEIPT) {
                    receiptSuccess = false
                    receiptTitle = if(service?.pending != null) "结果待确认" else "操作未完成"
                    receiptDetail = if(service?.pending != null) "请查询原回执，勿重复发送" else "请核实提示与车辆状态"
                }
                if(e is SessionExpiredException) {loggedIn = false;cars = emptyList();selected = null;state = JSONObject();page = Page.LOGIN}
            }
            runOnUiThread {busy = false;if(!isFinishing && !isDestroyed) draw()}
        }
    }
    private fun loadCars() {
        cars = gateway().vehicles().filter {it.optString("platform") in listOf("0","1","zhiyun")}
        val vin = selected?.optString("vin") ?: prefs.getString("vin",null)
        selected = cars.firstOrNull {it.optString("vin") == vin} ?: cars.singleOrNull()
        state = JSONObject()
        selected?.let {state = gateway().state(it.getString("vin"))}
        if(selected == null) page = Page.CARS
    }
    private fun name(car: JSONObject) = car.optString("vehicleName").ifBlank {"我的爱车"}
    private fun identity(car: JSONObject) = "${name(car)} · ${car.optString("vin").takeLast(4)}"
    private fun shape(color: Int, radius: Int = 18) = GradientDrawable().apply {setColor(color);cornerRadius = dp(radius).toFloat()}
    private fun column() = LinearLayout(this).apply {orientation = LinearLayout.VERTICAL;gravity = Gravity.CENTER_HORIZONTAL}
    private fun row() = LinearLayout(this).apply {orientation = LinearLayout.HORIZONTAL;gravity = Gravity.CENTER}
    private fun label(value: String, size: Float = 12f, color: Int = white, bold: Boolean = false) = TextView(this).apply {
        text = value;textSize = size;setTextColor(color);gravity = Gravity.CENTER;includeFontPadding = false
        typeface = Typeface.create("sans-serif",if(bold) Typeface.BOLD else Typeface.NORMAL)
    }
    private fun text(value: String, size: Float = 12f, color: Int = white, bold: Boolean = false): TextView = label(value,size,color,bold).also {content.addView(it,LinearLayout.LayoutParams(-1,-2))}
    private fun gap(n: Int = 6) {content.addView(View(this),LinearLayout.LayoutParams(1,dp(n)))}
    private fun interact(view: View, enabled: Boolean = true, action: () -> Unit) {
        val active = enabled && !busy
        view.isEnabled = active;view.alpha = if(active) 1f else .35f
        view.isClickable = true;view.isFocusable = true
        view.background = RippleDrawable(ColorStateList.valueOf(0x337DE9CD),view.background,null)
        view.accessibilityDelegate = object: View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View,info: android.view.accessibility.AccessibilityNodeInfo) {super.onInitializeAccessibilityNodeInfo(host,info);info.className = Button::class.java.name}
        }
        view.setOnClickListener {if(!busy && view.isEnabled) {view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);action()}}
    }
    private fun button(title: String, primary: Boolean = false, enabled: Boolean = true, action: () -> Unit): TextView {
        val v = label(title,13f,if(primary) bg else white,true).apply {
            minHeight = dp(44);setPadding(dp(8),dp(10),dp(8),dp(10));background = shape(if(primary) mint else card)
        }
        interact(v,enabled,action);content.addView(v,LinearLayout.LayoutParams(-1,-2).apply {topMargin = dp(6)})
        return v
    }
    private fun tile(title: String, icon: Int, enabled: Boolean = true, primary: Boolean = false, action: () -> Unit): View {
        val box = column().apply {gravity = Gravity.CENTER;background = shape(if(primary) mint else card,16);contentDescription = title}
        box.addView(ImageView(this).apply {setImageResource(icon);imageTintList = ColorStateList.valueOf(if(primary) bg else mint);importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO},LinearLayout.LayoutParams(dp(20),dp(20)))
        box.addView(label(title,11f,if(primary) bg else white,true).apply {importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO},LinearLayout.LayoutParams(-1,-2).apply {topMargin = dp(4)})
        interact(box,enabled,action)
        return box
    }
    private fun pair(a: View,b: View,height: Int = 52) {
        val r = row();r.addView(a,LinearLayout.LayoutParams(0,dp(height),1f).apply {marginEnd = dp(4)});r.addView(b,LinearLayout.LayoutParams(0,dp(height),1f).apply {marginStart = dp(4)})
        content.addView(r,LinearLayout.LayoutParams(-1,dp(height)))
    }
    private fun go(next: Page) {if(busy) return;page = next;error = null;savedScroll = 0;scrollPage = null;draw()}
    private fun heading(title: String, subtitle: String? = null) {
        text(title,16f,white,true)
        if(subtitle != null) {gap(4);text(subtitle,10f,muted).apply {maxLines = 1;ellipsize = TextUtils.TruncateAt.END}}
        gap(8)
    }
    private fun draw() {
        if(scrollPage == page) savedScroll = scroll?.scrollY ?: savedScroll else savedScroll = 0
        scrollPage = page
        root = column().apply {setBackgroundColor(bg);setPadding(dp(26),dp(22),dp(26),dp(20))}
        setContentView(root)
        cooldownButton = null
        content = column()
        scroll = ScrollView(this).apply {isFillViewport = false;isVerticalScrollBarEnabled = false;overScrollMode = View.OVER_SCROLL_NEVER;addView(content)}
        scroll?.setOnGenericMotionListener {v,event ->
            if(event.action == android.view.MotionEvent.ACTION_SCROLL) {
                val delta = event.getAxisValue(android.view.MotionEvent.AXIS_SCROLL)
                if(delta != 0f) {(v as ScrollView).smoothScrollBy(0,(-delta * android.view.ViewConfiguration.get(this).scaledVerticalScrollFactor).toInt());true} else false
            } else false
        }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        error?.let {text(it,11f,amber);gap(6);savedScroll = 0}
        when(page) {
            Page.HOME -> home()
            Page.CONTROL -> controls()
            Page.MORE -> more()
            Page.CLIMATE -> climate()
            Page.CONFIRM -> confirmUI()
            Page.RECEIPT -> receiptUI()
            Page.CARS -> carsUI()
            Page.LOGIN -> loginUI()
            Page.LOGOUT -> logoutUI()
            Page.BLE -> bleUI()
        }
        if(busy) {gap(5);text("正在处理…",10f,mint)}
        if(page in listOf(Page.HOME,Page.CONTROL,Page.MORE) && loggedIn) nav()
        scroll?.post {scroll?.scrollTo(0,savedScroll)}
    }
    private fun footer(title: String, action: () -> Unit) {
        val v = label(title,11f,muted).apply {background = shape(card,16)}
        interact(v,action = action)
        root.addView(v,LinearLayout.LayoutParams(-1,dp(32)).apply {topMargin = dp(6)})
    }
    private fun nav() {
        val r = row()
        listOf(Page.HOME to "爱车",Page.CONTROL to "车控",Page.MORE to "更多").forEach {(target,title) ->
            val active = page == target
            val t = label(title,11f,if(active) mint else muted,active).apply {background = shape(if(active) Color.rgb(26,49,48) else bg,14)}
            interact(t) {go(target)}
            r.addView(t,LinearLayout.LayoutParams(0,dp(32),1f).apply {setMargins(dp(2),0,dp(2),0)})
        }
        root.addView(r,LinearLayout.LayoutParams(-1,dp(32)).apply {topMargin = dp(6)})
    }
    private fun locked() = when(state.optString("doorLock")) {"0" -> "已锁车";"1" -> "未锁车";else -> "门锁未知"}
    private fun air() = when(state.optString("airState")) {"0" -> "空调已开";"1" -> "空调已关";else -> "空调未知"}
    private fun home() {
        val car = selected
        if(car == null) {heading("我的爱车");text("请先选择车辆",12f,muted);button("选择车辆",true) {go(Page.CARS)};return}
        text(if(demo) "离线演示 · ${car.optString("vin").takeLast(4)}" else identity(car),11f,muted).apply {maxLines = 1;ellipsize = TextUtils.TruncateAt.END}
        gap(5)
        val range = state.optString("mileageSurplus").ifBlank {"—"}
        val r = row();r.addView(label(range,32f,white,true));r.addView(label(" km",11f,muted).apply {setPadding(0,dp(12),0,0)})
        content.addView(r);text("剩余续航",10f,muted)
        gap(6)
        val status = row();status.addView(label(locked(),11f,if(state.optString("doorLock") == "1") amber else mint),LinearLayout.LayoutParams(0,-2,1f));status.addView(label(air(),11f,muted),LinearLayout.LayoutParams(0,-2,1f));content.addView(status)
        gap(8)
        if(service?.pending != null) button("指令待确认 · 查询回执",true) {go(Page.RECEIPT)}
        else pair(tile("锁车",R.drawable.ic_lock,primary = true) {prepare(Action.LOCK)},tile("寻车",R.drawable.ic_find) {prepare(Action.FIND)},48)
    }
    private fun controls() {
        heading("快捷车控",selected?.let(::identity) ?: "请选择车辆")
        if(selected == null) {button("选择车辆",true) {go(Page.CARS)};return}
        val allowed = service?.pending == null
        if(!allowed) {button("指令待确认 · 查询回执",true) {go(Page.RECEIPT)};gap(6)}
        pair(tile("锁车",R.drawable.ic_lock,allowed) {prepare(Action.LOCK)},tile("解锁",R.drawable.ic_unlock,allowed) {prepare(Action.UNLOCK)},48)
        gap(6)
        pair(tile("寻车",R.drawable.ic_find,allowed) {prepare(Action.FIND)},tile("空调",R.drawable.ic_fan,allowed) {go(Page.CLIMATE)},48)
    }
    private fun more() {
        heading("车辆详情",if(demo) "离线演示 · 无真实车控" else "云端车况")
        val fuel = state.optString("oilSurplus").ifBlank {"—"}
        val battery = state.energy.batteryPercent?.toInt()?.toString()
        text(if(battery != null) "电量 $battery% · 油量 $fuel%" else "油量 $fuel%",14f,white,true)
        gap(5);text("更新时间 ${state.optString("time").ifBlank {"未知"}}",10f,muted)
        if(notice.isNotBlank()) {gap(5);text(notice,10f,mint)}
        button("刷新车况",enabled = selected != null) {
            val vin = selected!!.getString("vin")
            work {state = gateway().state(vin);notice = if(demo) "模拟车况已刷新" else "车况已刷新"}
        }
        button("切换车辆 · ${cars.size}",enabled = service?.pending == null) {go(Page.CARS)}
        if(service?.pending != null) button("查询原指令回执") {go(Page.RECEIPT)}
        button("蓝牙钥匙 · 无网近场控车") {go(Page.BLE)}
        button("退出登录") {go(Page.LOGOUT)}
    }
    private fun climate() {
        heading("空调 · " + when(state.optString("airState")) {"0" -> "已开启";"1" -> "已关闭";else -> "状态未知"})
        val step = row()
        val minus = label("−",24f,mint).apply {background = shape(card)};interact(minus,temperature > 16) {temperature--;draw()}
        val plus = label("+",24f,mint).apply {background = shape(card)};interact(plus,temperature < 30) {temperature++;draw()}
        step.addView(minus,LinearLayout.LayoutParams(dp(44),dp(44)));step.addView(label("$temperature°",28f,white,true),LinearLayout.LayoutParams(0,dp(44),1f));step.addView(plus,LinearLayout.LayoutParams(dp(44),dp(44)))
        minus.contentDescription = "降低温度";plus.contentDescription = "升高温度";content.addView(step)
        gap(5);text("运行 10 分钟",10f,muted)
        gap(5);pair(tile("开启",R.drawable.ic_fan,service?.pending == null,true) {prepare(Action.AIR_ON)},tile("关闭",R.drawable.ic_power,service?.pending == null) {prepare(Action.AIR_OFF)},46)
        footer("返回车控") {go(Page.CONTROL)}
    }
    private fun prepare(action: Action) {
        val car = selected ?: return
        if(service?.pending != null) {go(Page.RECEIPT);return}
        command = action;commandVIN = car.getString("vin");commandCar = identity(car);returnPage = page
        go(Page.CONFIRM)
    }
    private fun confirmUI() {
        val action = command ?: run {text("请返回重新选择操作");button("返回") {go(Page.CONTROL)};return}
        heading("确认${action.title}",commandCar)
        text(when(action) {Action.UNLOCK -> "请确认车辆周围安全";Action.AIR_ON -> "${temperature}°C · 10 分钟";Action.FIND -> "车辆将鸣笛闪灯";else -> "将向所选车辆发送指令"},11f,muted)
        gap(8)
        button("确认${action.title}",true) {
            val vin = commandVIN ?: return@button
            draftSecret = ""
            page = Page.RECEIPT;savedScroll = 0;scrollPage = null;receiptTitle = "正在发送";receiptDetail = action.title;receiptSuccess = false
            work {
                check(selected?.optString("vin") == vin) {"车辆已变化，请重新确认"}
                check(gateway().pending == null) {"请先查询原指令回执"}
                gateway().submit(action,vin,temperature,10)
                receiptTitle = "已受理";receiptDetail = "尚未确认执行，请查询回执"
            }
        }
        button("取消") {go(returnPage)}
    }
    private fun receiptUI() {
        val pending = service?.pending
        val icon = if(receiptSuccess) R.drawable.ic_check else R.drawable.ic_clock
        content.addView(ImageView(this).apply {setImageResource(icon);imageTintList = ColorStateList.valueOf(if(receiptSuccess) mint else amber)},LinearLayout.LayoutParams(dp(28),dp(28)))
        gap(5);text(if(pending != null && receiptTitle == "正在发送" && !busy) "结果待确认" else if(pending != null && receiptDetail.isBlank()) "指令待确认" else receiptTitle,18f,if(receiptSuccess) mint else white,true)
        gap(5);text(pending?.let {"车辆尾号 ${it.vin.takeLast(4)}"} ?: commandCar,10f,muted)
        gap(5);text(receiptDetail.ifBlank {"请查询原回执，勿重复发送"},11f,muted)
        if(pending != null) button("查询回执",true) {work {
            val result = gateway().receipt(false)
            receiptSuccess = result.status == "success"
            receiptTitle = when(result.status) {"success" -> if(demo) "模拟执行成功" else "执行成功";"failed" -> "执行失败";else -> "结果待确认"}
            receiptDetail = if(result.status == "success") "可刷新车况核实状态" else VehicleService.resultMessage(result)
        }}
        else if(!busy) button("刷新车况",true,selected != null) {work {selected?.let {state = gateway().state(it.getString("vin"))};page = Page.HOME}}
        footer("返回车控") {go(Page.CONTROL)}
    }
    private fun carsUI() {
        heading("选择车辆",if(cars.isEmpty()) "暂未获取到可控车辆" else "请核对车辆与尾号")
        cars.forEach {car -> button(identity(car),car == selected,service?.pending == null) {
            work {selected = car;state = JSONObject();prefs.edit().putString("vin",car.getString("vin")).apply();state = gateway().state(car.getString("vin"));page = Page.HOME}
        }}
        button("重新获取车辆") {work {loadCars()}}
        button("返回") {go(if(loggedIn) Page.MORE else Page.LOGIN)}
    }
    private fun logoutUI() {
        heading("退出登录？")
        text("待确认指令会保留\n重新登录后可查询回执",11f,muted);gap(8)
        button("退出登录",true) {work {gateway().logout();loggedIn = false;cars = emptyList();selected = null;state = JSONObject();draftSecret = "";page = Page.LOGIN}}
        button("取消") {go(Page.MORE)}
    }
    private fun input(hintText: String, type: Int, value: String, onChange: (String) -> Unit): EditText = EditText(this).apply {
        hint = hintText;inputType = type;textSize = 13f;isSingleLine = true;isEnabled = !busy
        setTextColor(white);setHintTextColor(muted);setPadding(dp(12),dp(8),dp(12),dp(8));background = shape(card,14);setText(value)
        addTextChangedListener(object: TextWatcher {override fun beforeTextChanged(s: CharSequence?,start: Int,count: Int,after: Int) {} ; override fun onTextChanged(s: CharSequence?,start: Int,before: Int,count: Int) {onChange(s.toString())};override fun afterTextChanged(s: Editable?) {}})
        content.addView(this,LinearLayout.LayoutParams(-1,dp(44)).apply {topMargin = dp(6)})
    }
    private fun loginUI() {
        if(demo) {heading("演示已退出");text("重新打开离线演示即可继续",11f,muted);return}
        val zhiyun = VehicleProviders.active(this) == "zhiyun"
        heading(if(loginMode == "device") "设备验证" else VehicleProviders.title(VehicleProviders.active(this)) + "登录")
        if(sliderSession != null) {
            text("请用手机浏览器打开下面地址",11f,mint,true)
            gap(6)
            sliderAddress.split("\n").filter {it.isNotBlank()}.forEach { addr ->
                text("http://$addr",13f,white,true)
            }
            gap(6)
            text("在手机上拖动滑块完成验证，完成后手表会自动请求短信验证码。",10f,muted)
            gap(8)
            button("取消验证") {cancelSlider()}
            return
        }
        input("手机号",InputType.TYPE_CLASS_PHONE,draftPhone) {draftPhone = it}
        val secretField = input(if(loginMode == "password") "密码" else "验证码",if(loginMode == "password") InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_NUMBER,draftSecret) {draftSecret = it}
        if(loginMode != "password") cooldownButton = button(if(cooldown.remainingSeconds() > 0) "${cooldown.remainingSeconds()}秒" else "获取",enabled = cooldown.remainingSeconds() == 0) {
            val number = draftPhone.trim()
            if(!Regex("1[0-9]{10}").matches(number)) {error = "请输入11位手机号";draw();return@button}
            if(loginMode == "sms" && !zhiyun) {startSlider(number);return@button}
            work {
                check(cooldown.remainingSeconds() == 0) {"请等待 ${cooldown.remainingSeconds()} 秒再获取"}
                cooldown.begin()
                try {if(loginMode == "device") gateway().sendDeviceCode(number) else gateway().sms(number,null);notice = "验证码已请求"}
                catch(e: Exception) {if(SmsFailurePolicy.outcome(e) == SmsFailurePolicy.Outcome.REJECTED) cooldown.clear();throw e}
            }
        }
        if(loginMode != "password") {
            val send = cooldownButton!!
            send.contentDescription = "获取验证码"
            content.removeView(secretField);content.removeView(send)
            val codeRow = row()
            codeRow.addView(secretField,LinearLayout.LayoutParams(0,dp(44),1f))
            codeRow.addView(send,LinearLayout.LayoutParams(dp(58),dp(44)).apply {marginStart = dp(6)})
            content.addView(codeRow,LinearLayout.LayoutParams(-1,dp(44)).apply {topMargin = dp(6)})
        }
        button(if(loginMode == "device") "验证设备" else "登录",true) {
            val number = draftPhone.trim();val secret = draftSecret
            if(!Regex("1[0-9]{10}").matches(number)) {error = "请输入11位手机号";draw();return@button}
            if(secret.isBlank()) {error = if(loginMode == "password") "请输入密码" else "请输入验证码";draw();return@button}
            draftSecret = ""
            work {
                if(loginMode == "device") {gateway().verifyDevice(number,secret);loginMode = "sms";notice = "已验证，请获取登录验证码"}
                else {gateway().login(number,secret,loginMode != "password");loggedIn = true;page = Page.HOME;loadCars()}
            }
        }
        if(notice.isNotBlank()) {gap(5);text(notice,10f,mint)}
        if(!zhiyun) button(if(loginMode == "password") "改用验证码登录" else "改用密码登录") {draftSecret = "";loginMode = if(loginMode == "password") "sms" else "password";draw()}
        else button(if(loginMode == "device") "返回登录" else "需要设备验证？") {draftSecret = "";loginMode = if(loginMode == "device") "sms" else "device";draw()}
        button("切换至${if(zhiyun) "奇瑞汽车" else "智云互联"}",enabled = service?.pending == null) {
            val next = if(zhiyun) "chery" else "zhiyun"
            work {
                val nextService = VehicleProviders.service(applicationContext,next)
                check(getSharedPreferences("preferences",MODE_PRIVATE).edit().putString("vehicleProvider",next).commit()) {"平台设置保存失败"}
                service = nextService;draftSecret = "";loginMode = "sms";notice = "";loggedIn = gateway().restore()
                if(loggedIn) {page = Page.HOME;loadCars()}
            }
        }
        gap(8);text("需手表联网 · 凭证本机加密保存",10f,muted)
    }
    private fun startSlider(number: String) {
        if(sliderSession != null || busy) return
        if(!Regex("1[0-9]{10}").matches(number)) {error = "请输入11位手机号";draw();return}
        try {
            val session = SliderSession(number) { System.nanoTime() / 1_000_000_000.0 }
            val server = SliderLanServer(session, onMessage = { msg -> runOnUiThread { handleSliderMessage(session, msg) } }, onFailure = { })
            server.start()
            sliderSession = session; sliderServer = server
            val ips = SliderLanServer.localAddresses()
            sliderAddress = (if(ips.isEmpty()) listOf("请先连接Wi-Fi") else ips).joinToString("\n") { "$it:${server.port}" }
            notice = ""; error = null; draw()
        } catch(e: Exception) {
            error = "无法启动局域网验证：" + (e.message ?: "请检查网络")
            draw()
        }
    }

    private fun handleSliderMessage(session: SliderSession, msg: String) {
        if(sliderSession !== session) return
        try {
            val result = session.acceptMessage(msg, sliderSource)
            if(result == "verified") {
                sliderServer?.stop(); sliderServer = null; sliderAddress = ""
                sendSmsWithSlider(session)
            } else if(result == "cancelled") {
                cancelSlider()
            }
        } catch(e: Exception) {
            sliderServer?.stop(); sliderServer = null; sliderAddress = ""
            try { session.cancel() } catch (_: Exception) {}
            sliderSession = null
            error = "滑块验证失败，请重试"
            draw()
        }
    }

    private fun sendSmsWithSlider(session: SliderSession) {
        if(busy) {session.cancel();sliderSession = null;draw();return}
        busy = true; error = null; draw()
        val number = draftPhone.trim()
        VehicleExecution.executor.execute {
            try {
                check(sliderSession === session && session.status == "verified") {"验证已过期，请重新获取"}
                check(cooldown.remainingSeconds() == 0) {"请等待 ${cooldown.remainingSeconds()} 秒再获取"}
                cooldown.begin()
                try { gateway().smsSlider(number, session); notice = "验证码请求已受理，请查收短信" }
                catch(e: Exception) { if(SmsFailurePolicy.outcome(e) == SmsFailurePolicy.Outcome.REJECTED) cooldown.clear(); throw e }
            } catch(e: Exception) {
                error = VehicleService.message(e)
            }
            runOnUiThread {
                try { session.cancel() } catch (_: Exception) {}
                sliderSession = null
                busy = false
                if(!isFinishing && !isDestroyed) draw()
            }
        }
    }

    private fun cancelSlider() {
        sliderServer?.stop(); sliderServer = null; sliderAddress = ""
        try { sliderSession?.cancel() } catch (_: Exception) {}
        sliderSession = null
        notice = "已取消滑块验证"
        draw()
    }

    private fun bleUI() {
        val car = selected
        heading("蓝牙钥匙", if(car == null) "请先选择车辆" else identity(car))
        if(car == null) {button("选择车辆",true) {go(Page.CARS)};footer("返回") {go(Page.MORE)};return}
        text("身份：" + (if(ble?.identityReady == true) "已创建" else "未创建") + " · 钥匙材料：" + (if(ble?.materialReady == true) "已就绪" else "未领取"),10f,muted)
        gap(4)
        text(bleState,13f,if(ble?.canControl == true) mint else white,true)
        if(bleDetail.isNotBlank()) {gap(3);text(bleDetail,10f,muted)}
        gap(6)
        button("准备本机钥匙（创建身份 / 领料）",true) {
            ensureBlePermissions {
                val c = selected ?: return@ensureBlePermissions
                work {
                    val b = ble ?: WatchBle(applicationContext) { title, detail -> runOnUiThread { bleState = title; bleDetail = detail; val keep = !title.contains("失败") && title != "已断开"; if(keep) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if(page == Page.BLE && !busy && !isFinishing) draw() } }.also { ble = it }
                    b.prepare(c) { title, detail -> bleState = title; bleDetail = detail }
                    bleState = b.stateText
                }
            }
        }
        button("连接车辆",enabled = ble?.materialReady == true) {
            ensureBlePermissions {
                val c = selected ?: return@ensureBlePermissions
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                work {
                    val b = ble ?: return@work
                    b.connect(c)
                }
            }
        }
        gap(4)
        pair(tile("蓝牙解锁",R.drawable.ic_unlock,ble?.canControl == true) {bleControl(CheryBleKeyClient.ControlCommand.UNLOCK)},tile("蓝牙上锁",R.drawable.ic_lock,ble?.canControl == true) {bleControl(CheryBleKeyClient.ControlCommand.LOCK)},48)
        button("断开蓝牙") {ble?.stop();bleState = "已断开";bleDetail = "";draw()}
        gap(4)
        text("首次使用：先准备本机钥匙，再靠近车辆连接；成功后无网也能解闭锁。",9f,muted)
        footer("返回") {go(Page.MORE)}
    }

    private fun bleControl(command: CheryBleKeyClient.ControlCommand) {
        val b = ble ?: return
        work {
            b.control(command) { ok, msg ->
                if(ok) {notice = command.title + "：" + msg} else {error = msg}
                draw()
            }
        }
    }

    private fun ensureBlePermissions(onReady: () -> Unit) {
        val needed = ArrayList<String>()
        if(android.os.Build.VERSION.SDK_INT >= 31) {
            if(checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_SCAN)
            if(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if(needed.isEmpty()) {onReady();return}
        blePermCallback = onReady
        requestPermissions(needed.toTypedArray(), blePermRequest)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if(requestCode == blePermRequest) {
            val cb = blePermCallback; blePermCallback = null
            if(grantResults.isNotEmpty() && grantResults.all {it == PackageManager.PERMISSION_GRANTED}) cb?.invoke()
            else {error = "需要授予蓝牙/附近设备权限";bleState = "未授权蓝牙";draw()}
        }
    }

    override fun onDestroy() {window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);handler.removeCallbacks(cooldownTick);try {sliderServer?.stop()} catch (_: Exception) {};try {sliderSession?.cancel()} catch (_: Exception) {};ble?.close();super.onDestroy()}
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {navigateBack()}
    private fun navigateBack() {
        if(busy) return
        if(page == Page.BLE) window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        when(page) {
            Page.CONFIRM -> go(returnPage)
            Page.CLIMATE,Page.RECEIPT -> go(Page.CONTROL)
            Page.LOGOUT,Page.CARS -> go(if(loggedIn) Page.MORE else Page.LOGIN)
            Page.BLE -> go(Page.MORE)
            Page.CONTROL,Page.MORE -> go(Page.HOME)
            else -> finish()
        }
    }
}
