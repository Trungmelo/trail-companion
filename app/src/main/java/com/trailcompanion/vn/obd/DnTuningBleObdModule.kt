package com.trailcompanion.vn.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Module kết nối BLE thực tế tới cục OBD DN Tuning qua Nordic UART Service (chỉ đọc - Read-Only).
 * - Hỗ trợ quét BLE, lưu thiết bị gần nhất, tự đọc khung cảm biến 53 byte (0xA1 ... 0x5E).
 * - Hỗ trợ chế độ Mô phỏng chạy xe (Demo) để kiểm thử Tab, Cảnh báo & Cửa sổ nổi ngay khi chưa nổ máy.
 * - Dữ liệu chỉ dùng nội bộ trên thiết bị người lái (không gửi lên nhóm MQTT).
 */
class DnTuningBleObdModule(
    private val context: Context
) : ObdModuleContract {

    override val isModuleAvailable: Boolean = true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _config = MutableStateFlow(loadSavedConfig())
    val config: StateFlow<VehicleMonitorConfig> = _config.asStateFlow()

    private val _scannedDevices = MutableStateFlow<List<BleScannedDevice>>(emptyList())
    val scannedDevices: StateFlow<List<BleScannedDevice>> = _scannedDevices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var savedFuelTripKm: Float = prefs.getFloat(KEY_FUEL_TRIP_KM, 0f).coerceAtLeast(0f)
    private var savedFuelConsumedLiters: Float = prefs.getFloat(KEY_FUEL_CONSUMED_LITERS, -1f).let { raw ->
        if (raw >= 0f) raw else (savedFuelTripKm * _config.value.avgFuelLitersPer100Km / 100f)
    }
    private var lastSavedFuelPersistMs: Long = 0L
    private var lastEcuFrameTimestampMs: Long = 0L
    private val ectHistoryWindow = ArrayDeque<Pair<Long, Float>>()

    private val _telemetryState = MutableStateFlow(buildInitialTelemetry())
    override val telemetryState: StateFlow<ObdVehicleTelemetry> = _telemetryState.asStateFlow()

    private val _diagnosticState = MutableStateFlow(ObdDiagnosticState())
    val diagnosticState: StateFlow<ObdDiagnosticState> = _diagnosticState.asStateFlow()

    private val rxLock = Any()
    private val logTimeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var bluetoothGatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null
    private var mtuFallbackJob: Job? = null
    private var scanJob: Job? = null
    private var pollJob: Job? = null
    private var demoJob: Job? = null
    private var rxBuffer = ByteArray(0)
    private var rawRxHistory = ByteArray(0)
    private var elmAsciiAccumulator = StringBuilder()
    private var dnFramesCount = 0
    private var elmFramesCount = 0
    private var cccdWriteSucceeded = false
    private var activeProtocol = DetectedObdProtocol.UNKNOWN
    private var smoothedRpm = 0f
    private var activeScanCallback: ScanCallback? = null
    private var lastCriticalBeepMs = 0L

    private fun buildInitialTelemetry(): ObdVehicleTelemetry {
        val cfg = _config.value
        val fuel = VehicleAlertEvaluator.computeFuelEstimateFromConsumed(
            consumedLiters = savedFuelConsumedLiters,
            fuelTripKm = savedFuelTripKm,
            config = cfg
        )
        val base = ObdVehicleTelemetry(
            status = ObdConnectionStatus.DISCONNECTED,
            adapterName = prefs.getString(KEY_LAST_DEVICE_NAME, null) ?: "Chưa kết nối",
            adapterMac = prefs.getString(KEY_LAST_DEVICE_MAC, null),
            fuelTripKm = (savedFuelTripKm * 10f).roundToInt() / 10f,
            fuelConsumedLiters = fuel.consumedLiters,
            averageFuelLitersPer100Km = fuel.averageLitersPer100Km,
            fuelMeteringSource = if (cfg.useInjectorFuelMetering) "Chờ OBD (GPS dự phòng)" else "GPS dự phòng",
            estimatedFuelRemainingPercent = fuel.remainingPercent,
            estimatedFuelRemainingLiters = fuel.remainingLiters,
            estimatedFuelRangeKm = fuel.remainingRangeKm
        )
        val alerts = VehicleAlertEvaluator.evaluateAlerts(base, cfg)
        return base.copy(
            activeAlerts = alerts,
            highestAlertSeverity = alerts.firstOrNull()?.severity
        )
    }

    private fun loadSavedConfig(): VehicleMonitorConfig {
        val raw = prefs.getString(KEY_CONFIG_JSON, null) ?: return VehicleMonitorConfig()
        return runCatching { json.decodeFromString<VehicleMonitorConfig>(raw) }
            .getOrDefault(VehicleMonitorConfig())
    }

    fun updateConfig(transform: (VehicleMonitorConfig) -> VehicleMonitorConfig) {
        val updated = transform(_config.value)
        _config.value = updated
        runCatching {
            prefs.edit().putString(KEY_CONFIG_JSON, json.encodeToString(updated)).apply()
        }
        recomputeFuelAndAlerts()
    }

    fun resetFuelTankFull() {
        savedFuelTripKm = 0f
        savedFuelConsumedLiters = 0f
        prefs.edit()
            .putFloat(KEY_FUEL_TRIP_KM, 0f)
            .putFloat(KEY_FUEL_CONSUMED_LITERS, 0f)
            .apply()
        recomputeFuelAndAlerts()
    }

    /**
     * Đổ đầy bình và tự hiệu chuẩn lưu lượng kim phun (cc/phút) theo đúng số lít cột bơm cây xăng hiển thị.
     * Giúp đo cực chuẩn trên xe đã thay kim độ / lên bài trái cam cò mà không cần biết sẵn mã kim.
     */
    fun refuelFullAndCalibrate(actualLitersPumped: Float?): String {
        val cfg = _config.value
        val oldFlow = cfg.injectorFlowCcPerMin
        val estConsumed = savedFuelConsumedLiters
        val tripKm = savedFuelTripKm

        val msg = if (actualLitersPumped != null && actualLitersPumped >= 0.3f) {
            val calibratedFlow = VehicleAlertEvaluator.computeCalibratedInjectorFlow(
                currentFlowCcPerMin = oldFlow,
                appEstimatedConsumedLiters = estConsumed,
                actualRefueledLiters = actualLitersPumped
            )
            val newAvgPer100 = if (tripKm >= 10f) {
                (((actualLitersPumped / tripKm) * 100f).coerceIn(1.5f, 12.0f) * 10f).roundToInt() / 10f
            } else {
                cfg.avgFuelLitersPer100Km
            }

            if (calibratedFlow != null) {
                updateConfig {
                    it.copy(
                        injectorFlowCcPerMin = calibratedFlow,
                        avgFuelLitersPer100Km = newAvgPer100
                    )
                }
                "Đã hiệu chuẩn kim phun: ${oldFlow.roundToInt()} → ${calibratedFlow.roundToInt()} cc/phút (bơm ${String.format("%.2f", actualLitersPumped)}L / app tính ${String.format("%.2f", estConsumed)}L) & đặt lại bình 100%!"
            } else {
                updateConfig { it.copy(avgFuelLitersPer100Km = newAvgPer100) }
                "Đã đặt lại bình 100%! (Chạy thêm ≥ 0.3L khi nối OBD để tự hiệu chuẩn kim phun)."
            }
        } else {
            "Đã đặt lại bình xăng 100% (Trip 0.0 km)"
        }

        resetFuelTankFull()
        return msg
    }

    fun resetSessionPeaks() {
        _telemetryState.update { cur ->
            cur.copy(
                peakRpm = cur.engineRpm ?: 0,
                peakEctCelsius = cur.coolantTempExact,
                minBatteryVoltage = cur.batteryVoltage,
                maxBatteryVoltage = cur.batteryVoltage
            )
        }
    }

    /**
     * Nhận cập nhật tốc độ & quãng đường đi được từ GPS:
     * - Khi ĐANG kết nối OBD và bật đo kim phun: xăng được tích phân trực tiếp bằng INJ × RPM (không cộng trùng GPS).
     * - Khi CHƯA/MẤT kết nối OBD: tự cộng bù theo quãng đường GPS × L/100km (Hybrid).
     */
    fun onGpsRideUpdate(speedKmh: Float, deltaDistanceMeters: Double) {
        val cfg = _config.value
        val isLiveInjectorActive = cfg.useInjectorFuelMetering &&
            _telemetryState.value.status == ObdConnectionStatus.CONNECTED

        if (deltaDistanceMeters in 1.0..1_500.0) {
            val deltaKm = (deltaDistanceMeters / 1_000.0).toFloat()
            savedFuelTripKm += deltaKm
            if (!isLiveInjectorActive) {
                savedFuelConsumedLiters += deltaKm * (cfg.avgFuelLitersPer100Km / 100f)
            }
            prefs.edit()
                .putFloat(KEY_FUEL_TRIP_KM, savedFuelTripKm)
                .putFloat(KEY_FUEL_CONSUMED_LITERS, savedFuelConsumedLiters)
                .apply()
        }
        val roundedSpeed = speedKmh.roundToInt().coerceAtLeast(0)
        _telemetryState.update { cur ->
            val fuel = VehicleAlertEvaluator.computeFuelEstimateFromConsumed(
                consumedLiters = savedFuelConsumedLiters,
                fuelTripKm = savedFuelTripKm,
                config = cfg
            )
            val instantPer100 = cur.instantFuelFlowLitersPerHour?.let { flow ->
                VehicleAlertEvaluator.computeInstantLitersPer100Km(flow, roundedSpeed)
            }
            val next = cur.copy(
                gpsSpeedKmh = roundedSpeed,
                fuelTripKm = (savedFuelTripKm * 10f).roundToInt() / 10f,
                fuelConsumedLiters = fuel.consumedLiters,
                instantFuelLitersPer100Km = instantPer100,
                averageFuelLitersPer100Km = fuel.averageLitersPer100Km,
                fuelMeteringSource = if (isLiveInjectorActive) "ECU (INJ×RPM)" else "GPS dự phòng",
                estimatedFuelRemainingPercent = fuel.remainingPercent,
                estimatedFuelRemainingLiters = fuel.remainingLiters,
                estimatedFuelRangeKm = fuel.remainingRangeKm
            )
            val alerts = VehicleAlertEvaluator.evaluateAlerts(next, cfg)
            next.copy(
                activeAlerts = alerts,
                highestAlertSeverity = alerts.firstOrNull()?.severity
            )
        }
    }

    private fun recomputeFuelAndAlerts() {
        val cfg = _config.value
        val fuel = VehicleAlertEvaluator.computeFuelEstimateFromConsumed(
            consumedLiters = savedFuelConsumedLiters,
            fuelTripKm = savedFuelTripKm,
            config = cfg
        )
        _telemetryState.update { cur ->
            val isLiveInj = cfg.useInjectorFuelMetering && cur.status == ObdConnectionStatus.CONNECTED
            val next = cur.copy(
                fuelTripKm = (savedFuelTripKm * 10f).roundToInt() / 10f,
                fuelConsumedLiters = fuel.consumedLiters,
                averageFuelLitersPer100Km = fuel.averageLitersPer100Km,
                fuelMeteringSource = if (isLiveInj) "ECU (INJ×RPM)" else "GPS dự phòng",
                estimatedFuelRemainingPercent = fuel.remainingPercent,
                estimatedFuelRemainingLiters = fuel.remainingLiters,
                estimatedFuelRangeKm = fuel.remainingRangeKm
            )
            val alerts = VehicleAlertEvaluator.evaluateAlerts(next, cfg)
            next.copy(
                activeAlerts = alerts,
                highestAlertSeverity = alerts.firstOrNull()?.severity
            )
        }
    }

    fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    @SuppressLint("MissingPermission")
    fun startBleScan(durationMs: Long = 10_000L): Result<Unit> {
        if (!hasBlePermissions()) {
            val msg = "Chưa có quyền Bluetooth BLE. Vui lòng cấp quyền dò & kết nối thiết bị ở gần."
            _telemetryState.update { it.copy(lastErrorMessage = msg) }
            return Result.failure(SecurityException(msg))
        }
        val adapter = getBluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            val msg = "Bluetooth đang tắt. Hãy bật Bluetooth trên điện thoại rồi thử lại."
            _telemetryState.update { it.copy(lastErrorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
        }
        val scanner = adapter.bluetoothLeScanner
            ?: return Result.failure(IllegalStateException("Máy không hỗ trợ Bluetooth Low Energy (BLE)."))

        stopDemoSimulation()
        stopBleScan()

        val foundMap = LinkedHashMap<String, BleScannedDevice>()
        _scannedDevices.value = emptyList()
        _isScanning.value = true
        _telemetryState.update {
            it.copy(
                status = if (it.status == ObdConnectionStatus.CONNECTED) it.status else ObdConnectionStatus.SCANNING,
                lastErrorMessage = null
            )
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val mac = device.address ?: return
                val name = result.scanRecord?.deviceName ?: device.name ?: "Thiết bị BLE ($mac)"
                val serviceUuids = result.scanRecord?.serviceUuids.orEmpty()
                val hasKnownObdUuid = serviceUuids.any { pUuid ->
                    val u = pUuid.uuid
                    u == DnTuningPacketParser.NUS_SERVICE_UUID ||
                        u == ObdDiagnosticAnalyzer.HM10_SERVICE_UUID ||
                        u == ObdDiagnosticAnalyzer.ELM_FFF0_SERVICE_UUID ||
                        u == ObdDiagnosticAnalyzer.VEEPEAK_18F0_SERVICE_UUID
                }

                val item = BleScannedDevice(
                    name = name,
                    macAddress = mac,
                    rssi = result.rssi,
                    hasNordicUartService = hasKnownObdUuid
                )
                synchronized(foundMap) {
                    foundMap[mac] = item
                    _scannedDevices.value = foundMap.values.sortedWith(
                        compareByDescending<BleScannedDevice> { it.hasNordicUartService }
                            .thenByDescending { isLikelyObdName(it.name) }
                            .thenByDescending { it.rssi }
                    )
                }
            }

            override fun onScanFailed(errorCode: Int) {
                _isScanning.value = false
                _telemetryState.update {
                    it.copy(
                        status = if (it.status == ObdConnectionStatus.SCANNING) ObdConnectionStatus.DISCONNECTED else it.status,
                        lastErrorMessage = "Quét BLE lỗi (mã $errorCode). Hãy kiểm tra Bluetooth & Vị trí."
                    )
                }
            }
        }

        activeScanCallback = callback
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        runCatching {
            scanner.startScan(null, settings, callback)
        }.onFailure { err ->
            _isScanning.value = false
            return Result.failure(err)
        }

        scanJob = scope.launch {
            delay(durationMs)
            stopBleScan()
        }
        return Result.success(Unit)
    }

    @SuppressLint("MissingPermission")
    fun stopBleScan() {
        scanJob?.cancel()
        scanJob = null
        val cb = activeScanCallback
        activeScanCallback = null
        if (cb != null && hasBlePermissions()) {
            runCatching { getBluetoothAdapter()?.bluetoothLeScanner?.stopScan(cb) }
        }
        _isScanning.value = false
        _telemetryState.update {
            if (it.status == ObdConnectionStatus.SCANNING) {
                it.copy(status = ObdConnectionStatus.DISCONNECTED)
            } else {
                it
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun startScanAndConnect(macAddress: String?): Result<Unit> {
        val targetMac = macAddress ?: prefs.getString(KEY_LAST_DEVICE_MAC, null)
            ?: return startBleScan()
        return connectToMac(targetMac)
    }

    @SuppressLint("MissingPermission")
    fun connectToMac(macAddress: String, displayName: String? = null): Result<Unit> {
        if (!hasBlePermissions()) {
            val msg = "Chưa có quyền Bluetooth BLE."
            _telemetryState.update { it.copy(lastErrorMessage = msg) }
            return Result.failure(SecurityException(msg))
        }
        val adapter = getBluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            val msg = "Vui lòng bật Bluetooth trước khi kết nối."
            _telemetryState.update { it.copy(lastErrorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
        }

        stopDemoSimulation()
        stopBleScan()
        closeGattInternal()

        val device: BluetoothDevice = runCatching { adapter.getRemoteDevice(macAddress) }
            .getOrElse {
                return Result.failure(IllegalArgumentException("Địa chỉ MAC BLE không hợp lệ: $macAddress"))
            }

        val resolvedName = displayName ?: runCatching { device.name }.getOrNull() ?: macAddress
        prefs.edit()
            .putString(KEY_LAST_DEVICE_MAC, macAddress)
            .putString(KEY_LAST_DEVICE_NAME, resolvedName)
            .apply()

        synchronized(rxLock) {
            rxBuffer = ByteArray(0)
            rawRxHistory = ByteArray(0)
            elmAsciiAccumulator.setLength(0)
            dnFramesCount = 0
            elmFramesCount = 0
            cccdWriteSucceeded = false
            activeProtocol = DetectedObdProtocol.UNKNOWN
        }
        smoothedRpm = 0f
        _diagnosticState.value = ObdDiagnosticState(
            isProbing = true,
            diagnosisVerdictVn = "Đang kết nối BLE và dò cấu trúc dịch vụ GATT của $resolvedName..."
        )
        appendDiagLog("BLE", "Kết nối tới $resolvedName ($macAddress)...")

        _telemetryState.update {
            it.copy(
                status = ObdConnectionStatus.CONNECTING,
                adapterName = resolvedName,
                adapterMac = macAddress,
                framesReceived = 0L,
                lastErrorMessage = null
            )
        }

        bluetoothGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, gattCallback)
        }
        return Result.success(Unit)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                appendDiagLog("BLE", "Đã nối GATT thành công (status=0). Đang xin MTU=185...")
                mtuFallbackJob?.cancel()
                mtuFallbackJob = scope.launch {
                    delay(1_500L)
                    if (bluetoothGatt == gatt && _diagnosticState.value.discoveredServices.isEmpty()) {
                        appendDiagLog("WARN", "MTU callback chậm, tự động gọi discoverServices()...")
                        runCatching { gatt.discoverServices() }
                    }
                }
                val mtuReqOk = runCatching { gatt.requestMtu(185) }.getOrDefault(false)
                if (!mtuReqOk) {
                    mtuFallbackJob?.cancel()
                    appendDiagLog("BLE", "Thiết bị không nhận requestMtu, gọi discoverServices() ngay.")
                    runCatching { gatt.discoverServices() }
                }
            } else {
                mtuFallbackJob?.cancel()
                pollJob?.cancel()
                writeCharacteristic = null
                notifyCharacteristic = null
                val errorNote = if (status != BluetoothGatt.GATT_SUCCESS) {
                    "Ngắt kết nối BLE (mã $status). Kiểm tra khóa điện xe đã bật ON chưa."
                } else {
                    null
                }
                appendDiagLog("BLE", "Ngắt kết nối GATT (status=$status, newState=$newState)")
                _diagnosticState.update { it.copy(isProbing = false) }
                _telemetryState.update {
                    it.copy(
                        status = ObdConnectionStatus.DISCONNECTED,
                        lastErrorMessage = errorNote
                    )
                }
                runCatching { gatt.close() }
                if (bluetoothGatt == gatt) bluetoothGatt = null
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mtuFallbackJob?.cancel()
            appendDiagLog("BLE", "MTU đàm phán: $mtu bytes (status=$status). Đang dò GATT Services...")
            _diagnosticState.update { it.copy(negotiatedMtu = mtu) }
            gatt.discoverServices()
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            mtuFallbackJob?.cancel()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                appendDiagLog("WARN", "discoverServices thất bại (status=$status)")
                _diagnosticState.update {
                    it.copy(
                        isProbing = false,
                        diagnosisVerdictVn = "Không dò được GATT Services trên thiết bị BLE (status=$status)."
                    )
                }
                _telemetryState.update {
                    it.copy(
                        status = ObdConnectionStatus.DISCONNECTED,
                        lastErrorMessage = "Không dò được dịch vụ BLE trên cục OBD."
                    )
                }
                return
            }

            // Chọn kênh UART đa chuẩn: Nordic UART -> HM-10 -> ELM FFF0 -> Veepeak 18F0 -> Custom GATT
            val resolved = resolveUartProfile(gatt)
            writeCharacteristic = resolved.writeChar
            notifyCharacteristic = resolved.notifyChar

            val serviceSummaries = gatt.services.map { svc ->
                ObdGattServiceSummary(
                    uuid = svc.uuid.toString(),
                    knownLabel = ObdDiagnosticAnalyzer.knownServiceLabel(svc.uuid),
                    characteristics = svc.characteristics.map { ch ->
                        ObdGattCharSummary(
                            uuid = ch.uuid.toString(),
                            propertiesText = describeCharProperties(ch.properties),
                            isSelectedWrite = ch.uuid == resolved.writeChar?.uuid,
                            isSelectedNotify = ch.uuid == resolved.notifyChar?.uuid
                        )
                    }
                )
            }

            appendDiagLog(
                "BLE",
                "Tìm thấy ${serviceSummaries.size} service • Chọn profile: ${resolved.profileName} " +
                    "(TX=${resolved.writeChar?.uuid?.toString()?.take(8) ?: "NONE"}, " +
                    "RX=${resolved.notifyChar?.uuid?.toString()?.take(8) ?: "NONE"})"
            )
            _diagnosticState.update {
                it.copy(
                    selectedTransportProfile = resolved.profileName,
                    discoveredServices = serviceSummaries
                )
            }

            val notifyChar = resolved.notifyChar
            if (notifyChar == null) {
                appendDiagLog("WARN", "Không tìm thấy characteristic có Notify hoặc Indicate!")
                refreshDiagnosisVerdict()
                _diagnosticState.update { it.copy(isProbing = false) }
                _telemetryState.update {
                    it.copy(
                        status = ObdConnectionStatus.CONNECTED,
                        lastErrorMessage = "Đã nối BLE nhưng thiết bị thiếu kênh Notify/Indicate. Xem mục Chẩn đoán bên dưới."
                    )
                }
                return
            }

            val supportsNotify = (notifyChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
            val supportsIndicate = (notifyChar.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            val descriptorVal = if (supportsNotify) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            val modeName = if (supportsNotify) "NOTIFY" else if (supportsIndicate) "INDICATE" else "NONE"

            val localSetOk = gatt.setCharacteristicNotification(notifyChar, true)
            _diagnosticState.update { it.copy(notifyMode = "$modeName (local=$localSetOk)") }
            appendDiagLog("BLE", "Bật $modeName cho ${notifyChar.uuid.toString().take(8)} (local=$localSetOk)")

            val cccd = notifyChar.getDescriptor(DnTuningPacketParser.CCCD_UUID)
            if (cccd != null) {
                val writeSubmitted = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(cccd, descriptorVal) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = descriptorVal
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(cccd)
                    }
                }.getOrDefault(false)
                appendDiagLog("BLE", "Gửi lệnh ghi CCCD ($modeName): submitted=$writeSubmitted")
                if (!writeSubmitted) {
                    cccdWriteSucceeded = false
                    _diagnosticState.update { it.copy(cccdWriteStatus = "Gửi CCCD thất bại") }
                    onNotifyReady(gatt)
                }
            } else {
                cccdWriteSucceeded = true
                _diagnosticState.update { it.copy(cccdWriteStatus = "Không cần CCCD (OK)") }
                onNotifyReady(gatt)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (descriptor.uuid == DnTuningPacketParser.CCCD_UUID) {
                cccdWriteSucceeded = (status == BluetoothGatt.GATT_SUCCESS)
                val statusLabel = if (cccdWriteSucceeded) "OK (status=0)" else "LỖI (status=$status)"
                _diagnosticState.update { it.copy(cccdWriteStatus = statusLabel) }
                appendDiagLog(if (cccdWriteSucceeded) "BLE" else "WARN", "Kết quả ghi CCCD: $statusLabel")
                onNotifyReady(gatt)
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _diagnosticState.update { it.copy(txSuccessCount = it.txSuccessCount + 1) }
            } else {
                _diagnosticState.update { it.copy(txFailCount = it.txFailCount + 1) }
                appendDiagLog("WARN", "Ghi TX thất bại trên ${characteristic.uuid.toString().take(8)} (status=$status)")
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val chunk = characteristic.value ?: return
            handleIncomingBleBytes(chunk)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleIncomingBleBytes(value)
        }
    }

    private data class ResolvedUartProfile(
        val profileName: String,
        val writeChar: BluetoothGattCharacteristic?,
        val notifyChar: BluetoothGattCharacteristic?
    )

    private fun resolveUartProfile(gatt: BluetoothGatt): ResolvedUartProfile {
        // 1. Nordic UART Service (DN Tuning / nRF52)
        gatt.getService(DnTuningPacketParser.NUS_SERVICE_UUID)?.let { svc ->
            val w = svc.getCharacteristic(DnTuningPacketParser.NUS_WRITE_CHAR_UUID)
                ?: svc.characteristics.firstOrNull { isCharWritable(it) }
            val n = svc.getCharacteristic(DnTuningPacketParser.NUS_NOTIFY_CHAR_UUID)
                ?: svc.characteristics.firstOrNull { isCharNotifiable(it) }
            if (n != null) return ResolvedUartProfile("Nordic UART (6E400001)", w, n)
        }

        // 2. HM-10 / JDY / CC2541 BLE Serial (0xFFE0 -> 0xFFE1)
        gatt.getService(ObdDiagnosticAnalyzer.HM10_SERVICE_UUID)?.let { svc ->
            val c = svc.getCharacteristic(ObdDiagnosticAnalyzer.HM10_CHAR_UUID)
            val w = c?.takeIf { isCharWritable(it) } ?: svc.characteristics.firstOrNull { isCharWritable(it) }
            val n = c?.takeIf { isCharNotifiable(it) } ?: svc.characteristics.firstOrNull { isCharNotifiable(it) }
            if (n != null) return ResolvedUartProfile("HM-10 BLE Serial (FFE0)", w, n)
        }

        // 3. ELM327 / Vgate BLE (0xFFF0 -> FFF2 write / FFF1 notify)
        gatt.getService(ObdDiagnosticAnalyzer.ELM_FFF0_SERVICE_UUID)?.let { svc ->
            val w = svc.getCharacteristic(ObdDiagnosticAnalyzer.ELM_FFF2_WRITE_UUID)
                ?: svc.getCharacteristic(ObdDiagnosticAnalyzer.ELM_FFF1_NOTIFY_UUID)?.takeIf { isCharWritable(it) }
                ?: svc.characteristics.firstOrNull { isCharWritable(it) }
            val n = svc.getCharacteristic(ObdDiagnosticAnalyzer.ELM_FFF1_NOTIFY_UUID)
                ?: svc.characteristics.firstOrNull { isCharNotifiable(it) }
            if (n != null) return ResolvedUartProfile("ELM327 BLE (FFF0)", w, n)
        }

        // 4. Veepeak / OBDLink BLE (0x18F0 -> 2AF1 write / 2AF0 notify)
        gatt.getService(ObdDiagnosticAnalyzer.VEEPEAK_18F0_SERVICE_UUID)?.let { svc ->
            val w = svc.getCharacteristic(ObdDiagnosticAnalyzer.VEEPEAK_2AF1_WRITE_UUID)
                ?: svc.characteristics.firstOrNull { isCharWritable(it) }
            val n = svc.getCharacteristic(ObdDiagnosticAnalyzer.VEEPEAK_2AF0_NOTIFY_UUID)
                ?: svc.characteristics.firstOrNull { isCharNotifiable(it) }
            if (n != null) return ResolvedUartProfile("Veepeak / OBDLink (18F0)", w, n)
        }

        // 5. Fallback tự động tìm trên mọi Custom Service không phải hệ thống
        val customServices = gatt.services.filterNot { svc ->
            val lower = svc.uuid.toString().lowercase(Locale.US)
            ObdDiagnosticAnalyzer.STANDARD_GENERIC_SKIP_PREFIXES.any { lower.startsWith(it) }
        }
        for (svc in customServices) {
            val n = svc.characteristics.firstOrNull { isCharNotifiable(it) }
            val w = svc.characteristics.firstOrNull { isCharWritable(it) }
            if (n != null && w != null) {
                return ResolvedUartProfile("Custom GATT (${svc.uuid.toString().take(8).uppercase(Locale.US)})", w, n)
            }
        }
        // Fallback cuối: chỉ cần có kênh Notify (ECU tự stream không cần lệnh poll)
        for (svc in customServices) {
            val n = svc.characteristics.firstOrNull { isCharNotifiable(it) }
            if (n != null) {
                val w = customServices.flatMap { it.characteristics }.firstOrNull { isCharWritable(it) }
                return ResolvedUartProfile("Custom RX-Only (${svc.uuid.toString().take(8).uppercase(Locale.US)})", w, n)
            }
        }
        return ResolvedUartProfile("Không có kênh UART", null, null)
    }

    private fun isCharWritable(ch: BluetoothGattCharacteristic): Boolean {
        val p = ch.properties
        return (p and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
            (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
    }

    private fun isCharNotifiable(ch: BluetoothGattCharacteristic): Boolean {
        val p = ch.properties
        return (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
            (p and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
    }

    private fun describeCharProperties(props: Int): String = buildList {
        if ((props and BluetoothGattCharacteristic.PROPERTY_READ) != 0) add("R")
        if ((props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) add("W")
        if ((props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) add("WNR")
        if ((props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) add("NOTIFY")
        if ((props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) add("INDICATE")
    }.joinToString("/").ifBlank { "NONE" }

    private fun onNotifyReady(gatt: BluetoothGatt) {
        _telemetryState.update {
            it.copy(
                status = ObdConnectionStatus.CONNECTED,
                lastErrorMessage = null
            )
        }
        startAutoProbeAndReadOnlyLoop(gatt)
    }

    /**
     * Cho phép người dùng bấm "Tự dò loại OBD & Test lỗi" lại bất cứ lúc nào khi đang kết nối
     * (ví dụ sau khi vừa bật khóa điện ON hoặc nổ máy xe).
     */
    fun runManualDiagnosticProbe(): Result<Unit> {
        val gatt = bluetoothGatt
            ?: return Result.failure(IllegalStateException("Chưa kết nối cục OBD Bluetooth. Hãy bấm 'Dò cục OBD' trước."))
        synchronized(rxLock) {
            rawRxHistory = ByteArray(0)
            elmAsciiAccumulator.setLength(0)
            rxBuffer = ByteArray(0)
        }
        appendDiagLog("PROBE", "Người dùng kích hoạt chạy lại quy trình tự dò loại OBD...")
        startAutoProbeAndReadOnlyLoop(gatt)
        return Result.success(Unit)
    }

    fun clearDiagnosticLogs() {
        _diagnosticState.update { it.copy(logs = emptyList()) }
    }

    @SuppressLint("MissingPermission")
    private fun writeBytes(gatt: BluetoothGatt, payload: ByteArray, label: String = ""): Boolean {
        val ch = writeCharacteristic ?: return false
        val useNoResponse = (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val writeType = if (useNoResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(ch, payload, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                ch.writeType = writeType
                @Suppress("DEPRECATION")
                ch.value = payload
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(ch)
            }
        }.getOrDefault(false)

        _diagnosticState.update { cur ->
            cur.copy(
                txSentCount = cur.txSentCount + 1,
                txFailCount = if (ok) cur.txFailCount else cur.txFailCount + 1
            )
        }
        if (label.isNotBlank()) {
            appendDiagLog(
                if (ok) "TX" else "WARN",
                "$label (${if (ok) "gửi OK" else "gửi LỖI"})",
                hexBytes = ObdDiagnosticAnalyzer.formatHex(payload, 24),
                asciiPreview = ObdDiagnosticAnalyzer.formatSafeAscii(payload, 24)
            )
        }
        return ok
    }

    /**
     * Quy trình Tự dò loại OBD an toàn (100% chỉ đọc, không gửi lệnh ghi map):
     * 1) Nghe thụ động 1.2s xem ECU độ có tự stream dữ liệu không.
     * 2) Thử bộ lệnh chỉ-đọc DN Tuning (Heartbeat + Poll 0x69). Nếu nhận khung 53-byte -> chạy vòng lặp DN Tuning ~4Hz.
     * 3) Thử bộ lệnh chỉ-đọc ELM327 ASCII (`ATI`, `ATRV`, `ATDP`, `0100`). Nếu nhận ELM327 -> tự chạy vòng lặp đọc PID chuẩn!
     * 4) Nếu vẫn chưa khớp chuẩn nào -> phân tích mẫu byte thô HEX/ASCII, báo kết luận bắt bệnh & tiếp tục nghe thụ động.
     */
    private fun startAutoProbeAndReadOnlyLoop(gatt: BluetoothGatt) {
        pollJob?.cancel()
        pollJob = scope.launch {
            _diagnosticState.update {
                it.copy(
                    isProbing = true,
                    diagnosisVerdictVn = "Đang chạy quy trình tự dò loại OBD (an toàn chỉ đọc)..."
                )
            }

            // Giai đoạn 1: Nghe thụ động 1.2 giây xem ECU có tự phát gói tin không
            appendDiagLog("PROBE", "Bước 1/3: Nghe thụ động 1.2s (không gửi lệnh)...")
            delay(1_200L)

            if (dnFramesCount > 0) {
                activeProtocol = DetectedObdProtocol.DN_TUNING_BINARY
                finishProbeAndRunDnTuningLoop(gatt)
                return@launch
            }

            // Giai đoạn 2: Thử lệnh chỉ-đọc DN Tuning
            if (writeCharacteristic != null) {
                appendDiagLog("PROBE", "Bước 2/3: Thử lệnh chỉ-đọc DN Tuning (Heartbeat + Poll)...")
                repeat(2) { idx ->
                    if (!isActive) return@launch
                    writeBytes(gatt, DnTuningPacketParser.CMD_HEARTBEAT, "DN Heartbeat #${idx + 1}")
                    delay(380L)
                    if (dnFramesCount > 0) return@repeat
                }
                if (dnFramesCount == 0) {
                    repeat(2) { idx ->
                        if (!isActive) return@launch
                        val currentMap = _telemetryState.value.activeMapMode ?: 1
                        writeBytes(gatt, DnTuningPacketParser.buildReadOnlyPollCommand(currentMap), "DN Poll Map$currentMap #${idx + 1}")
                        delay(380L)
                        if (dnFramesCount > 0) return@repeat
                    }
                }
            }

            if (dnFramesCount > 0) {
                activeProtocol = DetectedObdProtocol.DN_TUNING_BINARY
                finishProbeAndRunDnTuningLoop(gatt)
                return@launch
            }

            // Giai đoạn 3: Thử lệnh ASCII chỉ-đọc chuẩn ELM327 / OBD-II (ATI, ATE0, ATRV, ATDP, 0100)
            if (writeCharacteristic != null) {
                appendDiagLog("PROBE", "Bước 3/3: Thử nhận diện chuẩn ELM327 OBD-II (ATI / ATRV / 0100)...")
                for (cmd in Elm327PacketParser.PROBE_COMMANDS) {
                    if (!isActive) return@launch
                    writeBytes(gatt, cmd.toByteArray(Charsets.US_ASCII), "ELM Probe '${cmd.trim()}'")
                    delay(420L)
                    if (dnFramesCount > 0) {
                        activeProtocol = DetectedObdProtocol.DN_TUNING_BINARY
                        finishProbeAndRunDnTuningLoop(gatt)
                        return@launch
                    }
                }
            }

            val isElmDetected = synchronized(rxLock) {
                val ascii = String(rawRxHistory, Charsets.US_ASCII)
                elmFramesCount > 0 ||
                    _diagnosticState.value.elmChipIdentity != null ||
                    Elm327PacketParser.looksLikeElm327Text(ascii)
            }

            if (isElmDetected) {
                activeProtocol = DetectedObdProtocol.ELM327_ASCII
                appendDiagLog("PROBE", "Nhận diện chuẩn ELM327 OBD-II! Chuyển sang chế độ đọc PID trực tiếp.")
                _diagnosticState.update { it.copy(isProbing = false) }
                refreshDiagnosisVerdict()
                runElm327LivePollingLoop(gatt)
                return@launch
            }

            // Chưa nhận diện được chuẩn cố định -> tổng hợp kết luận chẩn đoán & giữ kết nối nghe thụ động để bắt raw log
            _diagnosticState.update { it.copy(isProbing = false) }
            refreshDiagnosisVerdict()
            appendDiagLog("PROBE", "Hoàn tất dò tự động: ${_diagnosticState.value.diagnosisVerdictVn}")
        }
    }

    private suspend fun finishProbeAndRunDnTuningLoop(gatt: BluetoothGatt) {
        appendDiagLog("PROBE", "Khớp chuẩn DN Tuning 53-byte! Chuyển sang đọc cảm biến ~4Hz.")
        _diagnosticState.update { it.copy(isProbing = false) }
        refreshDiagnosisVerdict()
        while (scope.isActive && _telemetryState.value.status == ObdConnectionStatus.CONNECTED && bluetoothGatt == gatt) {
            val currentMap = _telemetryState.value.activeMapMode ?: 1
            writeBytes(gatt, DnTuningPacketParser.buildReadOnlyPollCommand(currentMap))
            delay(250L)
        }
    }

    private suspend fun runElm327LivePollingLoop(gatt: BluetoothGatt) {
        var idx = 0
        while (scope.isActive && _telemetryState.value.status == ObdConnectionStatus.CONNECTED && bluetoothGatt == gatt) {
            val cmd = Elm327PacketParser.LIVE_POLL_COMMANDS[idx % Elm327PacketParser.LIVE_POLL_COMMANDS.size]
            writeBytes(gatt, cmd.toByteArray(Charsets.US_ASCII))
            idx++
            delay(320L)
        }
    }

    private fun handleIncomingBleBytes(chunk: ByteArray) {
        if (chunk.isEmpty()) return

        val extractedFrames: List<ByteArray>
        val elmParsed: Elm327PacketParser.Elm327ParsedValues?
        val totalBytesNow: Int
        val hexSample: String
        val asciiSample: String

        synchronized(rxLock) {
            // 1. Lưu lịch sử raw RX (tối đa 512 byte gần nhất) cho Hộp Chẩn đoán
            val nextHistory = ByteArray(rawRxHistory.size + chunk.size)
            System.arraycopy(rawRxHistory, 0, nextHistory, 0, rawRxHistory.size)
            System.arraycopy(chunk, 0, nextHistory, rawRxHistory.size, chunk.size)
            rawRxHistory = if (nextHistory.size > 512) {
                nextHistory.copyOfRange(nextHistory.size - 512, nextHistory.size)
            } else {
                nextHistory
            }
            totalBytesNow = _diagnosticState.value.rxTotalBytes + chunk.size
            hexSample = ObdDiagnosticAnalyzer.formatHex(chunk, 48)
            asciiSample = ObdDiagnosticAnalyzer.formatSafeAscii(chunk, 60)

            // 2. Thử tách khung nhị phân 53 byte DN Tuning (đã bảo vệ đồng bộ rxLock!)
            val combined = ByteArray(rxBuffer.size + chunk.size)
            System.arraycopy(rxBuffer, 0, combined, 0, rxBuffer.size)
            System.arraycopy(chunk, 0, combined, rxBuffer.size, chunk.size)
            val extracted = DnTuningPacketParser.extractSensorFrames(combined)
            rxBuffer = extracted.remainingBuffer
            extractedFrames = extracted.frames

            // 3. Đồng thời thử gom chuỗi ASCII ELM327 nếu chưa khóa DN Tuning
            elmParsed = if (extractedFrames.isEmpty() && activeProtocol != DetectedObdProtocol.DN_TUNING_BINARY) {
                elmAsciiAccumulator.append(String(chunk, Charsets.US_ASCII))
                if (elmAsciiAccumulator.length > 512) {
                    elmAsciiAccumulator.delete(0, elmAsciiAccumulator.length - 256)
                }
                val text = elmAsciiAccumulator.toString()
                if (text.contains('>') || text.contains('\r') || text.contains('\n')) {
                    val parsed = Elm327PacketParser.parseResponse(text)
                    if (text.contains('>')) elmAsciiAccumulator.setLength(0)
                    parsed
                } else {
                    null
                }
            } else {
                null
            }
        }

        _diagnosticState.update { cur ->
            cur.copy(
                rxChunkCount = cur.rxChunkCount + 1,
                rxTotalBytes = totalBytesNow,
                lastRawHexPreview = hexSample,
                lastRawAsciiPreview = asciiSample,
                elmChipIdentity = elmParsed?.chipIdentity ?: cur.elmChipIdentity,
                elmProtocolName = elmParsed?.protocolName ?: cur.elmProtocolName
            )
        }

        // Ghi log 25 chunk RX đầu tiên (hoặc mỗi khi đang dò/chưa giải mã được) để không tràn bộ nhớ khi chạy lâu
        if (_diagnosticState.value.isProbing || (dnFramesCount == 0 && elmFramesCount == 0) || _diagnosticState.value.rxChunkCount <= 8) {
            appendDiagLog(
                "RX",
                "Nhận ${chunk.size}B",
                hexBytes = hexSample,
                asciiPreview = asciiSample
            )
        }

        val cfg = _config.value
        for (frame in extractedFrames) {
            val parsed = DnTuningPacketParser.parseSensorFrame(frame, cfg) ?: continue
            dnFramesCount++
            _diagnosticState.update { it.copy(validFramesCount = dnFramesCount + elmFramesCount) }
            applyParsedFrame(parsed, isDemo = false)
        }

        if (elmParsed != null && elmParsed.hasAnyLiveMetric) {
            elmFramesCount++
            _diagnosticState.update { it.copy(validFramesCount = dnFramesCount + elmFramesCount) }
            applyElm327Metrics(elmParsed)
        }

        if (!_diagnosticState.value.isProbing && dnFramesCount == 0 && elmFramesCount == 0) {
            refreshDiagnosisVerdict()
        }
    }

    private fun applyElm327Metrics(values: Elm327PacketParser.Elm327ParsedValues) {
        val cfg = _config.value
        val nowMs = System.currentTimeMillis()
        _telemetryState.update { cur ->
            val nextRpm = values.rpm ?: cur.engineRpm
            val nextEct = values.ectCelsius ?: cur.coolantTempExact
            val nextBat = values.batteryVoltage ?: cur.batteryVoltage
            val next = cur.copy(
                status = ObdConnectionStatus.CONNECTED,
                engineRpm = nextRpm,
                ecuSpeedKmh = values.vehicleSpeedKmh ?: cur.ecuSpeedKmh,
                coolantTempCelsius = nextEct?.roundToInt() ?: cur.coolantTempCelsius,
                coolantTempExact = nextEct,
                intakeAirTempCelsius = values.iatCelsius ?: cur.intakeAirTempCelsius,
                batteryVoltage = nextBat,
                throttlePercent = values.tpsPercent ?: cur.throttlePercent,
                mapKpa = values.mapKpa ?: cur.mapKpa,
                ignitionAdvanceDeg = values.ignitionDeg ?: cur.ignitionAdvanceDeg,
                peakRpm = maxOf(cur.peakRpm, nextRpm ?: 0),
                peakEctCelsius = when {
                    nextEct == null -> cur.peakEctCelsius
                    cur.peakEctCelsius == null -> nextEct
                    else -> maxOf(cur.peakEctCelsius, nextEct)
                },
                minBatteryVoltage = when {
                    nextBat == null || nextBat <= 1f -> cur.minBatteryVoltage
                    cur.minBatteryVoltage == null -> nextBat
                    else -> minOf(cur.minBatteryVoltage, nextBat)
                },
                maxBatteryVoltage = when {
                    nextBat == null || nextBat <= 1f -> cur.maxBatteryVoltage
                    cur.maxBatteryVoltage == null -> nextBat
                    else -> maxOf(cur.maxBatteryVoltage, nextBat)
                },
                framesReceived = cur.framesReceived + 1L,
                lastFrameTimestampMs = nowMs,
                lastErrorMessage = null
            )
            val alerts = VehicleAlertEvaluator.evaluateAlerts(next, cfg)
            next.copy(
                activeAlerts = alerts,
                highestAlertSeverity = alerts.firstOrNull()?.severity
            )
        }
    }

    private fun refreshDiagnosisVerdict() {
        val rawSnapshot = synchronized(rxLock) { rawRxHistory.copyOf() }
        val diag = _diagnosticState.value
        val analysis = ObdDiagnosticAnalyzer.analyzeSession(
            recentRxBytes = rawSnapshot,
            dnFramesDecoded = dnFramesCount,
            elmFramesDecoded = elmFramesCount,
            txSentCount = diag.txSentCount,
            txSuccessCount = diag.txSuccessCount,
            cccdWriteSucceeded = cccdWriteSucceeded,
            hasWriteChar = writeCharacteristic != null,
            hasNotifyChar = notifyCharacteristic != null,
            elmChipIdentity = diag.elmChipIdentity
        )
        _diagnosticState.update {
            it.copy(
                detectedProtocol = analysis.detectedProtocol,
                diagnosisVerdictVn = analysis.verdictVn,
                diagnosisSuggestionsVn = analysis.suggestionsVn
            )
        }
    }

    private fun appendDiagLog(
        tag: String,
        message: String,
        hexBytes: String? = null,
        asciiPreview: String? = null
    ) {
        val ts = synchronized(logTimeFormat) { logTimeFormat.format(Date()) }
        val entry = ObdDiagnosticLogEntry(
            timestampText = ts,
            tag = tag,
            message = message,
            hexBytes = hexBytes,
            asciiPreview = asciiPreview
        )
        _diagnosticState.update { cur ->
            val updated = (cur.logs + entry).takeLast(80)
            cur.copy(logs = updated)
        }
    }

    private fun applyParsedFrame(
        parsed: DnTuningPacketParser.ParsedSensorFrame,
        isDemo: Boolean
    ) {
        val cfg = _config.value
        val nowMs = System.currentTimeMillis()
        val prevFrameMs = lastEcuFrameTimestampMs
        lastEcuFrameTimestampMs = nowMs

        smoothedRpm = if (smoothedRpm == 0f || abs(parsed.rpm - smoothedRpm) > 2500f) {
            parsed.rpm.toFloat()
        } else {
            smoothedRpm * 0.45f + parsed.rpm * 0.55f
        }
        val displayRpm = smoothedRpm.roundToInt().coerceAtLeast(0)

        // Tính lưu lượng xăng tức thời từ INJ × RPM
        val instantFlowLph = VehicleAlertEvaluator.computeInstantFuelFlowLitersPerHour(
            rpm = parsed.rpm,
            injectionTimeMs = parsed.injectionMs,
            batteryVoltage = parsed.batteryVoltage,
            config = cfg
        )

        // Tích phân xăng tiêu thụ thực tế khi đang kết nối xe thật (không làm bẩn số liệu thật khi chạy Demo)
        if (!isDemo && cfg.useInjectorFuelMetering && prevFrameMs > 0L) {
            val dtMs = (nowMs - prevFrameMs).coerceIn(50L, 2_000L)
            val deltaLiters = instantFlowLph * (dtMs / 3_600_000f)
            if (deltaLiters > 0f && deltaLiters < 0.05f) {
                savedFuelConsumedLiters += deltaLiters
                if (nowMs - lastSavedFuelPersistMs >= 4_000L) {
                    lastSavedFuelPersistMs = nowMs
                    prefs.edit().putFloat(KEY_FUEL_CONSUMED_LITERS, savedFuelConsumedLiters).apply()
                }
            }
        }

        // Theo dõi tốc độ tăng nhiệt độ nước mát trong cửa sổ 20 giây gần nhất
        val ectRise20s = parsed.ectCelsius?.let { ectNow ->
            synchronized(ectHistoryWindow) {
                ectHistoryWindow.addLast(nowMs to ectNow)
                while (ectHistoryWindow.isNotEmpty() && nowMs - ectHistoryWindow.first().first > 20_000L) {
                    ectHistoryWindow.removeFirst()
                }
                if (ectHistoryWindow.size >= 4 && nowMs - ectHistoryWindow.first().first >= 5_000L) {
                    (ectNow - ectHistoryWindow.first().second).coerceAtLeast(0f)
                } else {
                    0f
                }
            }
        } ?: 0f

        val fuel = VehicleAlertEvaluator.computeFuelEstimateFromConsumed(
            consumedLiters = savedFuelConsumedLiters,
            fuelTripKm = savedFuelTripKm,
            config = cfg
        )

        var triggerCriticalBeep = false
        _telemetryState.update { cur ->
            val newPeakRpm = maxOf(cur.peakRpm, displayRpm)
            val newPeakEct = when {
                parsed.ectCelsius == null -> cur.peakEctCelsius
                cur.peakEctCelsius == null -> parsed.ectCelsius
                else -> maxOf(cur.peakEctCelsius, parsed.ectCelsius)
            }
            val newMinBat = when {
                parsed.batteryVoltage <= 1f -> cur.minBatteryVoltage
                cur.minBatteryVoltage == null -> parsed.batteryVoltage
                else -> minOf(cur.minBatteryVoltage, parsed.batteryVoltage)
            }
            val newMaxBat = when {
                parsed.batteryVoltage <= 1f -> cur.maxBatteryVoltage
                cur.maxBatteryVoltage == null -> parsed.batteryVoltage
                else -> maxOf(cur.maxBatteryVoltage, parsed.batteryVoltage)
            }
            val instantPer100 = VehicleAlertEvaluator.computeInstantLitersPer100Km(
                flowLitersPerHour = instantFlowLph,
                speedKmh = cur.gpsSpeedKmh
            )

            val next = cur.copy(
                status = if (isDemo) ObdConnectionStatus.DEMO_SIMULATION else ObdConnectionStatus.CONNECTED,
                engineRpm = displayRpm,
                coolantTempCelsius = parsed.ectCelsius?.roundToInt(),
                coolantTempExact = parsed.ectCelsius,
                ectVoltage = parsed.ectVoltage,
                ectRiseRateDegPer20s = (ectRise20s * 10f).roundToInt() / 10f,
                intakeAirTempCelsius = parsed.iatCelsius,
                iatVoltage = parsed.iatVoltage,
                batteryVoltage = parsed.batteryVoltage,
                throttlePercent = parsed.tpsPercent,
                throttleVoltage = parsed.tpsVoltage,
                mapKpa = parsed.mapKpa,
                mapVoltage = parsed.mapVoltage,
                afrRatio = parsed.afrRatio,
                afrVoltage = parsed.afrVoltage,
                injectionTimeMs = parsed.injectionMs,
                ignitionAdvanceDeg = parsed.ignitionDeg,
                activeMapMode = parsed.mapMode,
                ecuFlags = parsed.flags,
                peakRpm = newPeakRpm,
                peakEctCelsius = newPeakEct,
                minBatteryVoltage = newMinBat,
                maxBatteryVoltage = newMaxBat,
                fuelTripKm = (savedFuelTripKm * 10f).roundToInt() / 10f,
                fuelConsumedLiters = fuel.consumedLiters,
                instantFuelFlowLitersPerHour = instantFlowLph,
                instantFuelLitersPer100Km = instantPer100,
                averageFuelLitersPer100Km = fuel.averageLitersPer100Km,
                fuelMeteringSource = when {
                    isDemo -> "Mô phỏng (INJ×RPM)"
                    cfg.useInjectorFuelMetering -> "ECU (INJ×RPM)"
                    else -> "GPS dự phòng"
                },
                estimatedFuelRemainingPercent = fuel.remainingPercent,
                estimatedFuelRemainingLiters = fuel.remainingLiters,
                estimatedFuelRangeKm = fuel.remainingRangeKm,
                framesReceived = cur.framesReceived + 1L,
                lastFrameTimestampMs = nowMs,
                lastErrorMessage = null
            )

            val alerts = VehicleAlertEvaluator.evaluateAlerts(next, cfg)
            val highest = alerts.firstOrNull()?.severity
            if (highest == VehicleAlertSeverity.CRITICAL && cfg.alertBeepEnabled) {
                triggerCriticalBeep = true
            }
            next.copy(
                activeAlerts = alerts,
                highestAlertSeverity = highest
            )
        }

        if (triggerCriticalBeep) {
            playCriticalBeepIfReady()
        }
    }

    private fun playCriticalBeepIfReady() {
        val now = System.currentTimeMillis()
        if (now - lastCriticalBeepMs < 8_000L) return
        lastCriticalBeepMs = now
        scope.launch {
            runCatching {
                val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
                tg.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 320)
                delay(380L)
                tg.release()
            }
        }
    }

    /**
     * Chế độ mô phỏng sinh động giúp bạn kiểm thử Tab Thông số xe, Cảnh báo quá nhiệt/sạc/xăng
     * và Cửa sổ nổi (Floating Window) ngay trên điện thoại trước khi cắm lên xe thật.
     */
    fun startDemoSimulation() {
        stopBleScan()
        closeGattInternal()
        demoJob?.cancel()
        smoothedRpm = 0f

        _telemetryState.update {
            it.copy(
                status = ObdConnectionStatus.DEMO_SIMULATION,
                adapterName = "Mô phỏng ECU DN Tuning (Demo)",
                adapterMac = "DEMO:00:11:22:33:44",
                lastErrorMessage = null
            )
        }

        demoJob = scope.launch {
            var tick = 0
            while (isActive) {
                val phase = tick * 0.14
                // Chu kỳ chạy đèo: tăng ga leo dốc -> nhiệt độ nước tăng dần đến ngưỡng cảnh báo để test trực quan
                val rpm = (3200 + (sin(phase) * 2800 + 2600)).roundToInt().coerceIn(1450, 9900)
                val tpsPct = ((rpm - 1400) / 85.0).roundToInt().coerceIn(0, 100)
                val tpsV = ((1.03f + (tpsPct / 100f) * 2.77f) * 100f).roundToInt() / 100f
                val ect = (86.0 + ((tick % 120) / 120.0) * 23.0).toFloat() // 86°C -> 109°C
                val iat = (34.0 + (sin(phase * 0.4) * 8.0 + 8.0)).toFloat()
                val bat = if (tick % 120 in 95..105) 11.7f else (13.8f + (sin(phase * 0.5) * 0.3f).toFloat())
                val afr = if (tpsPct > 65) 12.8f else 13.9f
                val injMs = ((1.8f + (tpsPct / 100f) * 6.5f) * 100f).roundToInt() / 100f
                val ignDeg = (12.0f + (rpm / 1000f) * 2.8f).coerceAtMost(38f)
                val mapKpa = (36f + (tpsPct / 100f) * 64f)

                val simSpeed = (rpm / 115).coerceIn(0, 88)
                _telemetryState.update { it.copy(gpsSpeedKmh = simSpeed) }

                applyParsedFrame(
                    DnTuningPacketParser.ParsedSensorFrame(
                        rpm = rpm,
                        tpsVoltage = tpsV,
                        tpsPercent = tpsPct,
                        ectCelsius = (ect * 10f).roundToInt() / 10f,
                        ectVoltage = 1.45f,
                        iatCelsius = (iat * 10f).roundToInt() / 10f,
                        iatVoltage = 2.10f,
                        mapVoltage = (mapKpa / 120f * 5f * 100f).roundToInt() / 100f,
                        mapKpa = (mapKpa * 10f).roundToInt() / 10f,
                        afrVoltage = 0.65f,
                        afrRatio = (afr * 10f).roundToInt() / 10f,
                        injectionMs = injMs,
                        ignitionDeg = (ignDeg * 10f).roundToInt() / 10f,
                        batteryVoltage = (bat * 10f).roundToInt() / 10f,
                        mapMode = 1,
                        flags = 1
                    ),
                    isDemo = true
                )
                tick++
                delay(350L)
            }
        }
    }

    fun stopDemoSimulation() {
        demoJob?.cancel()
        demoJob = null
        if (_telemetryState.value.status == ObdConnectionStatus.DEMO_SIMULATION) {
            _telemetryState.update {
                it.copy(
                    status = ObdConnectionStatus.DISCONNECTED,
                    adapterName = prefs.getString(KEY_LAST_DEVICE_NAME, null) ?: "Chưa kết nối",
                    adapterMac = prefs.getString(KEY_LAST_DEVICE_MAC, null)
                )
            }
        }
    }

    override suspend fun requestDtcFaultCodes(): Result<List<String>> {
        // ECU DN Tuning phát dòng cảm biến 53 byte trực tiếp, không dùng khung OBD-II Mode 03 chuẩn.
        return Result.success(_telemetryState.value.diagnosticTroubleCodes)
    }

    @SuppressLint("MissingPermission")
    private fun closeGattInternal() {
        mtuFallbackJob?.cancel()
        mtuFallbackJob = null
        pollJob?.cancel()
        pollJob = null
        writeCharacteristic = null
        notifyCharacteristic = null
        val gatt = bluetoothGatt
        bluetoothGatt = null
        if (gatt != null) {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    override fun disconnect() {
        stopBleScan()
        stopDemoSimulation()
        closeGattInternal()
        _telemetryState.update {
            it.copy(
                status = ObdConnectionStatus.DISCONNECTED,
                lastErrorMessage = null
            )
        }
    }

    private fun isLikelyObdName(name: String): Boolean {
        val up = name.uppercase()
        return up.contains("DN") || up.contains("TUNING") || up.contains("OBD") ||
            up.contains("ECU") || up.contains("ESP") || up.contains("UART") ||
            up.contains("ELM") || up.contains("VGATE") || up.contains("VLINK") ||
            up.contains("VEEPEAK") || up.contains("ARACER") || up.contains("REDLEO") ||
            up.contains("APITECH") || up.contains("UMA") || up.contains("JUKEN") ||
            up.contains("HM-") || up.contains("JDY")
    }

    companion object {
        private const val PREFS_NAME = "trail_vehicle_obd_prefs"
        private const val KEY_CONFIG_JSON = "vehicle_monitor_config_json"
        private const val KEY_LAST_DEVICE_MAC = "last_obd_mac"
        private const val KEY_LAST_DEVICE_NAME = "last_obd_name"
        private const val KEY_FUEL_TRIP_KM = "fuel_trip_km"
        private const val KEY_FUEL_CONSUMED_LITERS = "fuel_consumed_liters"
    }
}
