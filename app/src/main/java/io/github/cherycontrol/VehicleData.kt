package io.github.cherycontrol
object VehicleData {
 val paths=linkedMapOf("charge" to "/asd/v1/vehicle/charge","driveRecords" to "/asd/v1/vehicle/drive/record","driveDay" to "/asd/v1/vehicle/drive/record/day","driveLast" to "/asd/v1/vehicle/drive/record/last","driveDetail" to "/asd/v1/vehicle/drive/record/last/detail","driveState" to "/asd/v1/vehicle/drive/record/state","inspection" to "/asd/v1/vehicle/inspection","location" to "/asd/v1/vehicle/location","theft" to "/asd/v1/vehicle/theft","travel" to "/asd/v1/vehicle/travel")
 val dtspTrips=setOf("driveState","driveLast","driveDetail")
 fun keys(platform: String): List<String> = when(platform) {"0"->titles.keys.toList();"1"->listOf("state","permissions","driveState","driveLast","driveDetail");"2"->listOf("state","permissions");"qq"->listOf("state","charge","location");"zhiyun"->listOf("state","permissions");else->emptyList()}
 val titles=linkedMapOf("state" to "完整车况","permissions" to "车辆权限","charge" to "充电信息","driveRecords" to "行程记录","driveDay" to "每日行程","driveLast" to "最近行程","driveDetail" to "最近行程详情","driveState" to "行程状态","inspection" to "车辆检测报告","location" to "最近车辆位置","theft" to "防盗信息","travel" to "出行信息")
}
