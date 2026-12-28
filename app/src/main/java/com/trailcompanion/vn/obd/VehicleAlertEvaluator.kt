package com.trailcompanion.vn.obd

import kotlin.math.roundToInt

/**
 * Đánh giá cảnh báo an toàn vận hành xe (nóng máy/nước mát, tăng nhiệt đột ngột, ắc-quy/sạc,
 * vòng tua cao, thiếu xăng khi kéo ga) và tính toán tiêu thụ xăng Hybrid (INJ × RPM + GPS dự phòng).
 */
object VehicleAlertEvaluator {

    data class FuelEstimate(
        val consumedLiters: Float,
        val remainingPercent: Int,
        val remainingLiters: Float,
        val remainingRangeKm: Int,
        val averageLitersPer100Km: Float?
    )

    /**
     * Tính lưu lượng xăng tiêu thụ tức thời (Lít/giờ) từ RPM và thời gian mở kim phun (INJ ms)
     * cho động cơ 4 thì (1 lần phun mỗi 2 vòng trục khuỷu), có bù nhẹ thời gian trễ kim theo điện áp bình.
     */
    fun computeInstantFuelFlowLitersPerHour(
        rpm: Int,
        injectionTimeMs: Float,
        batteryVoltage: Float?,
        config: VehicleMonitorConfig
    ): Float {
        if (rpm <= 0 || injectionTimeMs <= 0f) return 0f
        val voltDelta = if (batteryVoltage != null && batteryVoltage > 6f) {
            (13.8f - batteryVoltage).coerceIn(-1.5f, 2.5f)
        } else {
            0f
        }
        val effectiveDeadTimeMs = (config.injectorDeadTimeMs + voltDelta * 0.08f).coerceIn(0.2f, 1.5f)
        val effectiveInjMs = (injectionTimeMs - effectiveDeadTimeMs).coerceAtLeast(0f)
        if (effectiveInjMs <= 0f) return 0f

        val dutyCycle = ((rpm.toFloat() * effectiveInjMs) / 120_000f).coerceIn(0f, 1f)
        val flowLitersPerHour = dutyCycle *
            config.injectorFlowCcPerMin.coerceIn(50f, 600f) *
            config.cylinderCount.coerceIn(1, 4) *
            0.06f
        return (flowLitersPerHour * 100f).roundToInt() / 100f
    }

    /**
     * Tính tiêu hao tức thời (L/100km) khi xe đang di chuyển (>= 8 km/h).
     */
    fun computeInstantLitersPer100Km(
        flowLitersPerHour: Float,
        speedKmh: Int
    ): Float? {
        if (speedKmh < 8) return null
        val lPer100 = (flowLitersPerHour * 100f / speedKmh.toFloat()).coerceIn(0f, 25f)
        return (lPer100 * 10f).roundToInt() / 10f
    }

    /**
     * Hiệu chuẩn lại lưu lượng kim phun (cc/phút) dựa trên số lít thực tế bơm tại cây xăng.
     * Chỉ cần 1-2 lần đổ đầy bình là độ chính xác đạt mức ±3-5% kể cả khi xe đã thay kim độ.
     */
    fun computeCalibratedInjectorFlow(
        currentFlowCcPerMin: Float,
        appEstimatedConsumedLiters: Float,
        actualRefueledLiters: Float
    ): Float? {
        if (appEstimatedConsumedLiters < 0.3f || actualRefueledLiters < 0.3f) return null
        val ratio = (actualRefueledLiters / appEstimatedConsumedLiters).coerceIn(0.45f, 2.2f)
        val calibrated = (currentFlowCcPerMin * ratio).coerceIn(60f, 500f)
        return calibrated.roundToInt().toFloat()
    }

    fun computeFuelEstimate(
        fuelTripKm: Float,
        config: VehicleMonitorConfig
    ): FuelEstimate {
        val consumptionPer100 = config.avgFuelLitersPer100Km.coerceAtLeast(0.5f)
        val consumedLiters = (fuelTripKm.coerceAtLeast(0f) * consumptionPer100) / 100f
        return computeFuelEstimateFromConsumed(
            consumedLiters = consumedLiters,
            fuelTripKm = fuelTripKm,
            config = config
        )
    }

    fun computeFuelEstimateFromConsumed(
        consumedLiters: Float,
        fuelTripKm: Float,
        config: VehicleMonitorConfig
    ): FuelEstimate {
        val capacity = config.tankCapacityLiters.coerceAtLeast(1.0f)
        val safeConsumed = consumedLiters.coerceAtLeast(0f)
        val remainingLiters = (capacity - safeConsumed).coerceAtLeast(0f)
        val remainingPercent = ((remainingLiters / capacity) * 100f).roundToInt().coerceIn(0, 100)

        val realAvgPer100 = if (fuelTripKm >= 5.0f && safeConsumed >= 0.15f) {
            ((safeConsumed / fuelTripKm) * 100f).coerceIn(1.2f, 15.0f)
        } else {
            null
        }
        val effectiveRate = realAvgPer100 ?: config.avgFuelLitersPer100Km.coerceAtLeast(0.5f)
        val remainingRangeKm = ((remainingLiters / effectiveRate) * 100f).roundToInt().coerceAtLeast(0)

        return FuelEstimate(
            consumedLiters = (safeConsumed * 100f).roundToInt() / 100f,
            remainingPercent = remainingPercent,
            remainingLiters = (remainingLiters * 10f).roundToInt() / 10f,
            remainingRangeKm = remainingRangeKm,
            averageLitersPer100Km = realAvgPer100?.let { (it * 10f).roundToInt() / 10f }
        )
    }

    fun evaluateAlerts(
        telemetry: ObdVehicleTelemetry,
        config: VehicleMonitorConfig
    ): List<VehicleAlert> {
        val alerts = mutableListOf<VehicleAlert>()

        // 1. Cảnh báo Nhiệt độ nước làm mát / động cơ (ECT)
        val ect = telemetry.coolantTempExact ?: telemetry.coolantTempCelsius?.toFloat()
        if (ect != null) {
            when {
                ect >= config.ectCriticalCelsius -> {
                    alerts.add(
                        VehicleAlert(
                            code = "ECT_CRITICAL",
                            severity = VehicleAlertSeverity.CRITICAL,
                            titleVn = "QUÁ NHIỆT NƯỚC LÀM MÁT (${ect.roundToInt()}°C)!",
                            detailVn = "Dừng nghỉ ngay, kiểm tra quạt két nước & mực nước làm mát tránh thổi ron / bó máy.",
                            metricBadge = "ECT ${ect.roundToInt()}°C"
                        )
                    )
                }
                ect >= config.ectWarningCelsius -> {
                    alerts.add(
                        VehicleAlert(
                            code = "ECT_WARNING",
                            severity = VehicleAlertSeverity.WARNING,
                            titleVn = "Máy đang nóng (${ect.roundToInt()}°C)",
                            detailVn = "Giảm ép ga, đi đều số để gió tản nhiệt hoặc nghỉ mát khi leo đèo dài.",
                            metricBadge = "ECT ${ect.roundToInt()}°C"
                        )
                    )
                }
            }

            // 1b. Cảnh báo nhiệt nước mát tăng vọt bất thường (dấu hiệu sớm mất nước mát / chết quạt két)
            if (ect >= 85f && ect < config.ectCriticalCelsius && telemetry.ectRiseRateDegPer20s >= 8.0f) {
                alerts.add(
                    VehicleAlert(
                        code = "ECT_RAPID_RISE",
                        severity = VehicleAlertSeverity.WARNING,
                        titleVn = "Nhiệt nước mát tăng vọt (+${telemetry.ectRiseRateDegPer20s.roundToInt()}°C / 20s)!",
                        detailVn = "Nhiệt độ tăng nhanh bất thường — chú ý kiểm tra quạt két & rò rỉ nước làm mát sớm.",
                        metricBadge = "+${telemetry.ectRiseRateDegPer20s.roundToInt()}°C"
                    )
                )
            }
        }

        // 2. Cảnh báo Điện áp ắc-quy & hệ thống sạc
        val batV = telemetry.batteryVoltage
        val rpm = telemetry.engineRpm ?: 0
        if (batV != null && batV > 1.0f) {
            when {
                batV > config.batteryHighVoltage -> {
                    alerts.add(
                        VehicleAlert(
                            code = "BAT_OVERVOLT",
                            severity = VehicleAlertSeverity.CRITICAL,
                            titleVn = "QUÁ ÁP SẠC (${String.format("%.1f", batV)}V)!",
                            detailVn = "Điện áp vượt ngưỡng an toàn (> ${config.batteryHighVoltage}V), dễ hỏng IC sạc / phù bình.",
                            metricBadge = "${String.format("%.1f", batV)}V"
                        )
                    )
                }
                rpm >= 1000 && batV < config.batteryLowVoltage -> {
                    alerts.add(
                        VehicleAlert(
                            code = "BAT_LOW_RUNNING",
                            severity = VehicleAlertSeverity.CRITICAL,
                            titleVn = "SẠC YẾU / TỤT ÁP (${String.format("%.1f", batV)}V)!",
                            detailVn = "Máy đang nổ nhưng điện áp dưới ${config.batteryLowVoltage}V — nguy cơ cạn bình chết máy giữa đường.",
                            metricBadge = "${String.format("%.1f", batV)}V"
                        )
                    )
                }
                rpm < 1000 && batV < 11.8f -> {
                    alerts.add(
                        VehicleAlert(
                            code = "BAT_WEAK_IDLE",
                            severity = VehicleAlertSeverity.WARNING,
                            titleVn = "Ắc-quy yếu (${String.format("%.1f", batV)}V)",
                            detailVn = "Điện áp bình thấp khi chưa nổ máy, chú ý khó đề khi dừng giữa cung vắng.",
                            metricBadge = "${String.format("%.1f", batV)}V"
                        )
                    )
                }
            }
        }

        // 3. Cảnh báo Sắp hết xăng (Hybrid INJ×RPM + GPS dự phòng)
        if (telemetry.estimatedFuelRemainingPercent <= 10 || telemetry.estimatedFuelRangeKm <= 20) {
            alerts.add(
                VehicleAlert(
                    code = "FUEL_CRITICAL",
                    severity = VehicleAlertSeverity.CRITICAL,
                    titleVn = "SẮP CẠN XĂNG (${telemetry.estimatedFuelRemainingPercent}% • ~${telemetry.estimatedFuelRangeKm} km)!",
                    detailVn = "Tìm trạm xăng ngay! Đã dùng ~${String.format("%.1f", telemetry.fuelConsumedLiters)}L (${telemetry.fuelMeteringSource}).",
                    metricBadge = "Xăng ${telemetry.estimatedFuelRemainingPercent}%"
                )
            )
        } else if (telemetry.estimatedFuelRemainingPercent <= config.fuelLowWarningPercent || telemetry.estimatedFuelRangeKm <= 45) {
            alerts.add(
                VehicleAlert(
                    code = "FUEL_LOW",
                    severity = VehicleAlertSeverity.WARNING,
                    titleVn = "Mực xăng thấp (${telemetry.estimatedFuelRemainingPercent}% • ~${telemetry.estimatedFuelRangeKm} km)",
                    detailVn = "Chủ động đổ xăng trước khi vào đoạn rừng / đèo vắng trạm.",
                    metricBadge = "Xăng ${telemetry.estimatedFuelRemainingPercent}%"
                )
            )
        }

        // 4. Cảnh báo Hỗn hợp quá nghèo xăng khi đang kéo ga tải lớn (rất quan trọng với xe đã lên trái/cam/cò)
        val afr = telemetry.afrRatio
        val tps = telemetry.throttlePercent ?: 0
        if (afr != null && rpm >= 4_000 && tps >= 40 && afr >= config.afrLeanWarning) {
            alerts.add(
                VehicleAlert(
                    code = "AFR_LEAN_LOAD",
                    severity = VehicleAlertSeverity.WARNING,
                    titleVn = "Hòa khí nghèo xăng khi kéo ga (AFR ${String.format("%.1f", afr)})",
                    detailVn = "Tránh kéo kịch ga kéo dài (TPS $tps% @ $rpm RPM) để bảo vệ đầu bò & piston.",
                    metricBadge = "AFR ${String.format("%.1f", afr)}"
                )
            )
        }

        // 5. Cảnh báo Vòng tua máy cao (Shift / Redline alert)
        if (rpm >= config.rpmShiftAlert) {
            alerts.add(
                VehicleAlert(
                    code = "RPM_HIGH",
                    severity = VehicleAlertSeverity.WARNING,
                    titleVn = "Vòng tua cao ($rpm RPM) — Lên số / giảm ga",
                    detailVn = "Đã chạm ngưỡng nhắc chuyển số (${config.rpmShiftAlert} RPM).",
                    metricBadge = "$rpm RPM"
                )
            )
        }

        // 6. Cảnh báo Nhiệt độ khí nạp cao (IAT)
        val iat = telemetry.intakeAirTempCelsius
        if (iat != null && iat >= config.iatWarningCelsius) {
            alerts.add(
                VehicleAlert(
                    code = "IAT_HIGH",
                    severity = VehicleAlertSeverity.INFO,
                    titleVn = "Khí nạp nóng (${iat.roundToInt()}°C)",
                    detailVn = "Không khí vào họng gió đang nóng, xe có thể lì máy nhẹ khi bò đèo chậm.",
                    metricBadge = "IAT ${iat.roundToInt()}°C"
                )
            )
        }

        return alerts.sortedByDescending { it.severity.ordinal }
    }
}
