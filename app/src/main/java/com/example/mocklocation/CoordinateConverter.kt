package com.example.mocklocation

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 坐标系转换工具：支持将高德/腾讯/微信地图常用的 GCJ-02（火星坐标系）
 * 精确反算为 Android 系统 LocationManager 底层所需的 WGS-84 原始 GPS 坐标。
 */
object CoordinateConverter {

    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323

    data class LatLng(val latitude: Double, val longitude: Double)

    /**
     * GCJ-02（火星坐标）转 WGS-84（GPS 原始坐标），采用迭代法将误差收敛到厘米级以内。
     */
    fun gcj02ToWgs84(gcjLat: Double, gcjLng: Double): LatLng {
        if (isOutOfChina(gcjLat, gcjLng)) {
            return LatLng(gcjLat, gcjLng)
        }
        var wgsLat = gcjLat
        var wgsLng = gcjLng
        repeat(5) {
            val mapped = wgs84ToGcj02(wgsLat, wgsLng)
            wgsLat += gcjLat - mapped.latitude
            wgsLng += gcjLng - mapped.longitude
        }
        return LatLng(wgsLat, wgsLng)
    }

    /**
     * WGS-84 转 GCJ-02
     */
    fun wgs84ToGcj02(wgsLat: Double, wgsLng: Double): LatLng {
        if (isOutOfChina(wgsLat, wgsLng)) {
            return LatLng(wgsLat, wgsLng)
        }
        var dLat = transformLat(wgsLng - 105.0, wgsLat - 35.0)
        var dLng = transformLng(wgsLng - 105.0, wgsLat - 35.0)
        val radLat = wgsLat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLng = (dLng * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
        return LatLng(wgsLat + dLat, wgsLng + dLng)
    }

    private fun isOutOfChina(lat: Double, lng: Double): Boolean {
        return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
