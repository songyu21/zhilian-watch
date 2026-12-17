package io.github.cherycontrol

import android.content.Context
import android.os.Handler
import android.os.Looper
import cn.wfsever.chery.blekey.AccountIdentityContext
import cn.wfsever.chery.blekey.CheryBleKeyClient
import cn.wfsever.chery.blekey.DiagnosticLog
import android.util.Log
import cn.wfsever.chery.blekey.provisioning.AuthorizationGate
import cn.wfsever.chery.blekey.provisioning.CheryInterop
import cn.wfsever.chery.blekey.provisioning.HttpsProvisioningTransport
import cn.wfsever.chery.blekey.provisioning.ProvisioningClient
import cn.wfsever.chery.blekey.provisioning.ProvisioningCredentials
import cn.wfsever.chery.blekey.provisioning.ProvisioningFailure
import cn.wfsever.chery.blekey.storage.AndroidEncryptedBlobStore
import cn.wfsever.chery.blekey.storage.AndroidTargetIdentity
import cn.wfsever.chery.blekey.storage.AuthorizedMaterialStore
import cn.wfsever.chery.blekey.protocol.VehicleMetadata
import cn.wfsever.chery.blekey.protocol.VehicleTarget
import io.github.cheryvehiclesdk.Session
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * 手表端蓝牙钥匙：复用 0.5.29 完整版中的官方安卓 BLE 实现。
 * 全部耗时方法都在后台线程调用，状态通过 emit 主线程回调。
 */
class WatchBle(private val ctx: Context, private val emit: (String, String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val prefs = ctx.getSharedPreferences("chery_ble_ui_prefs", Context.MODE_PRIVATE)
    private val gate = AuthorizationGate { action, vin -> /* 仅当前已登录账号操作 */ }
    private var namespace = ""
    private var phone = ""
    private var user = ""
    private var vin = ""
    private var blobs: AndroidEncryptedBlobStore? = null
    private var identity: AndroidTargetIdentity? = null
    private var materials: AuthorizedMaterialStore? = null
    private var provisioning: ProvisioningClient? = null
    private var client: CheryBleKeyClient? = null

    @Volatile var identityReady = false; private set
    @Volatile var materialReady = false; private set
    @Volatile var canControl = false; private set
    @Volatile var stateText = "未准备"
    private var diagnostics = DiagnosticLog(160)
    private var retryCar: JSONObject? = null
    private var retryLeft = 0

    private fun eventsTail(n: Int = 6): String {
        val lines = diagnostics.export().split('\n').filter { it.length > 12 && it[4] == '-' }
        return lines.takeLast(n).map { line ->
            val p = line.trim().split(Regex("\\s+"))
            if (p.size >= 2) p[1] else line
        }.joinToString(" → ")
    }

    private fun post(title: String, detail: String) {
        stateText = title
        val full = if (title.contains("失败") || title.contains("中断") || title.contains("断开")) {
            val tail = eventsTail()
            if (tail.isNotBlank()) detail + " ｜ 过程：" + tail else detail
        } else detail
        Log.i("CheryWatchBle", "$title | $full")
        main.post { emit(title, full) }
    }

    private val listener = object : CheryBleKeyClient.Listener {
        override fun onState(state: CheryBleKeyClient.State, message: String) {
            canControl = state == CheryBleKeyClient.State.SESSION_ESTABLISHED ||
                state == CheryBleKeyClient.State.IDENTITY_PENDING ||
                state == CheryBleKeyClient.State.IDENTITY_CONFIRMED ||
                state == CheryBleKeyClient.State.AUTHENTICATED_STATUS
            if (state == CheryBleKeyClient.State.FAILED || state == CheryBleKeyClient.State.STOPPED || state == CheryBleKeyClient.State.IDLE) canControl = false
            val title = when (state) {
                CheryBleKeyClient.State.SCANNING -> "正在查找车辆"
                CheryBleKeyClient.State.CONNECTING -> "正在连接车辆"
                CheryBleKeyClient.State.DISCOVERING, CheryBleKeyClient.State.SUBSCRIBING, CheryBleKeyClient.State.AUTHENTICATING -> "正在验证钥匙"
                CheryBleKeyClient.State.SESSION_ESTABLISHED -> "已建立加密会话"
                CheryBleKeyClient.State.IDENTITY_PENDING -> "正在核验车辆身份"
                CheryBleKeyClient.State.IDENTITY_CONFIRMED -> "车辆身份已确认"
                CheryBleKeyClient.State.AUTHENTICATED_STATUS -> "已连接车辆"
                CheryBleKeyClient.State.PAIRING_REQUIRED -> "等待系统配对"
                CheryBleKeyClient.State.FAILED -> "连接失败"
                CheryBleKeyClient.State.STOPPED, CheryBleKeyClient.State.IDLE -> "已断开"
            }
            if (state == CheryBleKeyClient.State.FAILED) {
                canControl = false
                val msg = message.ifBlank { "连接失败" }
                val scanFail = msg.startsWith("蓝牙扫描失败")
                val linkFail = msg.startsWith("连接已断开") || msg.startsWith("车辆蓝牙连接失败")
                val retryable = (scanFail || linkFail) && retryLeft > 0 && retryCar != null
                if (retryable) {
                    retryLeft--
                    val delay = if (scanFail) 6000L else 2000L
                    val what = if (scanFail) "蓝牙扫描暂时不可用" else "链路中断"
                    post("连接中断", "$what，${delay / 1000} 秒后自动重试（剩余 $retryLeft 次）")
                    main.postDelayed({ val c = retryCar; if (c != null) connectOnce(c) }, delay)
                } else {
                    BleKeepService.stop(ctx)
                    retryCar = null
                    post("连接失败", msg)
                }
            } else if (state == CheryBleKeyClient.State.STOPPED || state == CheryBleKeyClient.State.IDLE) {
                BleKeepService.stop(ctx)
                post(title, message ?: "")
            } else if (state == CheryBleKeyClient.State.AUTHENTICATED_STATUS || state == CheryBleKeyClient.State.IDENTITY_CONFIRMED) {
                post(title, "车辆已确认本机身份，可进行蓝牙解闭锁")
            } else {
                post(title, message ?: "")
            }
        }
        override fun onPairingCode(code: String?) {
            if (!code.isNullOrBlank()) post("等待系统配对", "请在系统蓝牙弹窗输入配对码：$code")
        }
        override fun onIdentityResult(confirmed: Boolean, result: Int, reason: Int) {
            if (confirmed) canControl = true
            post(if (confirmed) "车辆身份已确认" else "身份尚未确认", "result=$result reason=$reason")
        }
        override fun onAuthenticatedStatus(plaintext: ByteArray) {
            canControl = true
            post("已连接车辆", "已收到车辆加密回传校验，可蓝牙控车")
        }
        override fun onRssiUpdated(rssi: Int) { }
    }

    /** 读取当前登录态与车辆信息；没有身份时自动创建。 */
    private fun loadContext(car: JSONObject) {
        if (!car.optString("vin").equals(vin) || provisioning == null) {
            val raw = CheryChannelStore(SecureStore(ctx), false).read("session") ?: throw IllegalStateException("请先登录奇瑞账号")
            val session = Session.Companion.fromJson(raw)
            val sdk = session.sdk
            val token = sdk.optString("sdk_token")
            val uid = sdk.optString("dtspUserId")
            val ph = session.phone
            if (ph.isBlank() || uid.isBlank() || token.isBlank()) throw IllegalStateException("请刷新车辆列表以补齐钥匙登录信息")
            val ns = "blekey." + AppUpdateProtocol.digest("$ph|$uid".toByteArray(StandardCharsets.UTF_8))
            val b = AndroidEncryptedBlobStore(ctx.applicationContext, ns)
            val id = AndroidTargetIdentity.Companion.load(ns, b)
            namespace = ns; phone = ph; user = uid; vin = car.optString("vin")
            blobs = b; identity = id; identityReady = id != null
            materials = AuthorizedMaterialStore(b, gate)
            provisioning = id?.let {
                ProvisioningClient(CheryInterop.configuration(), ProvisioningCredentials(ph, uid, token), it, HttpsProvisioningTransport(), b, gate, { System.currentTimeMillis() }, { System.nanoTime() / 1_000_000L })
            }
        }
        materialReady = checkMaterial()
    }

    private fun ensureProvisioning(car: JSONObject): ProvisioningClient {
        loadContext(car)
        if (identity == null) {
            post("正在创建本机身份", "生成设备密钥并保存到本机安全存储…")
            val id = AndroidTargetIdentity.Companion.createExplicitly(namespace, blobs!!)
            identity = id; identityReady = true
            val raw = CheryChannelStore(SecureStore(ctx), false).read("session") ?: throw IllegalStateException("请先登录奇瑞账号")
            val sdk = Session.Companion.fromJson(raw).sdk
            provisioning = ProvisioningClient(CheryInterop.configuration(),
                ProvisioningCredentials(phone, user, sdk.optString("sdk_token")), id, HttpsProvisioningTransport(), blobs!!, gate, { System.currentTimeMillis() }, { System.nanoTime() / 1_000_000L })
        }
        return provisioning ?: throw IllegalStateException("钥匙服务尚未初始化，请先创建身份")
    }

    private fun checkMaterial(): Boolean {
        val id = identity ?: return false
        val m = materials ?: return false
        return try { m.loadSessionMaterial(vin, phone, id).destroy(); true } catch (_: Exception) { false }
    }

    /** 一键准备：创建身份 → 初始化钥匙服务 → 查询领取状态 → 下载本机钥匙。 */
    fun prepare(car: JSONObject, done: (String, String) -> Unit) {
        try {
            val p = ensureProvisioning(car)
            if (blobs!!.load("provisioning-session") == null) {
                post("正在初始化钥匙服务", "向云端登记本机数字钥匙身份…")
                try { p.initialize() } catch (e: ProvisioningFailure) { if (e.kind != "initialization-already-attempted") throw e }
            }
            if (checkMaterial()) {
                materialReady = true
                post("本机钥匙已就绪", "已保存钥匙材料，可靠近车辆点击「连接车辆」")
                done("本机钥匙已就绪", "已保存钥匙材料，可靠近车辆点击「连接车辆」")
                return
            }
            post("正在查询领取状态", "核对当前车辆授权状态…")
            val status = p.queryStatus(vin)
            val kt = status.keyType
            when (kt) { 1 -> prefs.edit().putInt("ble_role_$vin", 0).apply(); 2 -> prefs.edit().putInt("ble_role_$vin", 1).apply() }
            if (status.allowsDownload) {
                post("正在下载本机钥匙", "加密保存授权钥匙材料到本机…")
                try { p.download(vin, materials!!) } catch (e: ProvisioningFailure) { if (e.kind != "existing-material") throw e }
                materialReady = checkMaterial()
                val t = if (materialReady) "本机钥匙已就绪" else "钥匙下载完成但读取失败"
                post(t, if (materialReady) "钥匙材料已加密保存，可靠近车辆点击「连接车辆」" else "请重试或重新登录后再试")
                done(t, stateText)
            } else {
                materialReady = checkMaterial()
                val t = if (materialReady) "本机钥匙已就绪" else "当前无需重复领取"
                val d = if (materialReady) "本机已有可用钥匙材料，可点击「连接车辆」" else "云端当前未开放下载（keyType=$kt keyStatus=${status.keyStatus}），请先确认车辆已开通蓝牙钥匙"
                post(t, d); done(t, d)
            }
        } catch (e: Exception) {
            val msg = describe(e)
            post("准备失败", msg)
            done("准备失败", msg)
        }
    }

    /** 扫描并连接车辆，建立加密会话。 */
    fun connect(car: JSONObject) {
        retryCar = car
        retryLeft = 2
        diagnostics = DiagnosticLog(160)
        connectOnce(car)
    }

    private fun connectOnce(car: JSONObject) {
        try {
            val p = ensureProvisioning(car)
            val id = identity ?: throw IllegalStateException("本机身份缺失，请先准备本机钥匙")
            val store = materials ?: throw IllegalStateException("钥匙存储未就绪")
            canControl = false
            val bm = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)
            val adapter = bm?.adapter
            if (adapter == null || !adapter.isEnabled) {
                retryCar = null; retryLeft = 0
                BleKeepService.stop(ctx)
                post("连接失败", "手表蓝牙未开启，请先在系统设置中打开蓝牙后重试")
                return
            }
            post("正在准备连接", "读取车辆蓝牙标识与钥匙材料…")
            val sources = ArrayList<JSONObject>()
            sources.add(car)
            val cd = car.opt("customerData")
            if (cd is JSONObject) sources.add(cd) else if (cd is String && cd.isNotBlank()) { try { sources.add(JSONObject(cd)) } catch (_: Exception) {} }
            fun textOf(vararg keys: String): String? {
                val found = LinkedHashSet<String>()
                for (src in sources) for (k in keys) {
                    if (src.has(k) && !src.isNull(k)) { val v = src.opt(k)?.toString()?.trim(); if (!v.isNullOrEmpty()) found.add(v) }
                }
                if (found.size > 1) throw IllegalArgumentException("车辆蓝牙元数据冲突")
                return found.firstOrNull()
            }
            fun numOf(vararg keys: String): Int? = textOf(*keys)?.let { it.toIntOrNull() ?: throw IllegalArgumentException("车辆蓝牙元数据格式错误") }
            val metadata = VehicleMetadata(
                textOf("modelCode"), numOf("dkType"), textOf("bleNamePrefix", "prefix"),
                numOf("bleNameType", "nameType"), numOf("bleLocationType", "locationType"),
                numOf("bleAdvertisingType", "advertisingType"), numOf("pairCodeType"))
            val rawId = textOf("bleMac", "bleId") ?: (p.readVehicleIdentity(vin).rawBLEIdentifier ?: throw IllegalStateException("云端未返回车辆蓝牙标识"))
            val target = VehicleTarget.Companion.fromVerifiedVehicleList(vin, rawId, metadata, null)
            val material = store.loadSessionMaterial(vin, phone, id)
            val rolePref = prefs.getInt("ble_role_$vin", 0).coerceIn(0, 1)
            val accountCtx = AccountIdentityContext(vin, phone, user, id.deviceId, rolePref)
            client?.close()
            val c = CheryBleKeyClient(ctx.applicationContext, gate, listener, diagnostics)
            client = c
            BleKeepService.start(ctx)
            post("正在连接车辆", "正在扫描并建立近场蓝牙连接…")
            try { c.connect(target, material, accountCtx, 0L) } finally { material.destroy() }
        } catch (e: Exception) {
            canControl = false
            BleKeepService.stop(ctx)
            post("连接失败", describe(e))
        }
    }

    fun control(command: CheryBleKeyClient.ControlCommand, result: (Boolean, String) -> Unit) {
        val c = client
        if (c == null || !canControl) { result(false, "请先连接车辆建立加密会话"); return }
        try {
            c.sendControl(command) { ok, msg ->
                val text = msg ?: if (ok) "指令已执行" else "指令失败"
                main.post { result(ok, text) }
            }
        } catch (e: Exception) { result(false, describe(e)) }
    }

    fun stop() {
        canControl = false
        retryCar = null; retryLeft = 0
        try { client?.close() } catch (_: Exception) {}
        client = null
        BleKeepService.stop(ctx)
        post("已断开", "蓝牙连接已停止")
    }

    fun close() { canControl = false; retryCar = null; retryLeft = 0; try { client?.close() } catch (_: Exception) {}; client = null; BleKeepService.stop(ctx) }

    private fun describe(e: Exception): String = when (e) {
        is ProvisioningFailure -> "钥匙服务失败（${e.kind}）" + (e.message?.takeIf { it.isNotBlank() }?.let { "：${it.take(120)}" } ?: "")
        else -> e.message ?: e.javaClass.simpleName
    }
}