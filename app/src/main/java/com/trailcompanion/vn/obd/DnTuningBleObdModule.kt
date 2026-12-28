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

    private var bluetoothGatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var scanJob: Job? = null
    private var pollJob: Job? = null
    private var demoJob: Job? = null
    private var rxBuffer = ByteArray(0)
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
                val hasNus = serviceUuids.any { it == ParcelUuid(DnTuningPacketParser.NUS_SERVICE_UUID) }

                val item = BleScannedDevice(
                    name = name,
                    macAddress = mac,
                    rssi = result.rssi,
                    hasNordicUartService = hasNus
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

        rxBuffer = ByteArray(0)
        smoothedRpm = 0f

        _telemetryState.update {
            it.copy(
                status = ObdConnectionStatus.CONNECTING,
                adapterName = resolvedName,
                adapterMac = macAddress,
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
                runCatching { gatt.requestMtu(185) }
                    .onFailure { gatt.discoverServices() }
            } else {
                pollJob?.cancel()
                writeCharacteristic = null
                val errorNote = if (status != BluetoothGatt.GATT_SUCCESS) {
                    "Ngắt kết nối BLE (mã $status). Kiểm tra khóa điện xe đã bật ON chưa."
                } else {
                    null
                }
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
            gatt.discoverServices()
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _telemetryState.update {
                    it.copy(
                        status = ObdConnectionStatus.DISCONNECTED,
                        lastErrorMessage = "Không dò được dịch vụ BLE trên cục OBD."
                    )
                }
                return
            }

            val nusService = gatt.getService(DnTuningPacketParser.NUS_SERVICE_UUID)
            if (nusService == null) {
                _telemetryState.update {
                    it.copy(
                        status = ObdConnectionStatus.DISCONNECTED,
                        lastErrorMessage = "Thiết bị này không có Nordic UART Service (6e400001) của cục OBD DN Tuning."
                    )
                }
                gatt.disconnect()
                return
            }

            writeCharacteristic = nusService.getCharacteristic(DnTuningPacketParser.NUS_WRITE_CHAR_UUID)
            val notifyChar = nusService.getCharacteristic(DnTuningPacketParser.NUS_NOTIFY_CHAR_UUID)
            if (notifyChar == null) {
                _telemetryState.update {
                    it.copy(
                        status = ObdConnectionStatus.DISCONNECTED,
                        lastErrorMessage = "Thiếu kênh Notify (6e400003) trên thiết bị BLE."
                    )
                }
                gatt.disconnect()
                return
            }

            gatt.setCharacteristicNotification(notifyChar, true)
            val cccd = notifyChar.getDescriptor(DnTuningPacketParser.CCCD_UUID)
            if (cccd != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
            } else {
                onNotifyReady(gatt)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (descriptor.uuid == DnTuningPacketParser.CCCD_UUID) {
                onNotifyReady(gatt)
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

    private fun onNotifyReady(gatt: BluetoothGatt) {
        _telemetryState.update {
            it.copy(
                status = ObdConnectionStatus.CONNECTED,
                lastErrorMessage = null
            )
        }
        startReadOnlyPollingLoop(gatt)
    }

    @SuppressLint("MissingPermission")
    private fun writeBytes(gatt: BluetoothGatt, payload: ByteArray) {
        val ch = writeCharacteristic ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                }
                gatt.writeCharacteristic(ch, payload, writeType)
            } else {
                @Suppress("DEPRECATION")
                ch.value = payload
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(ch)
            }
        }
    }

    /**
     * Vòng lặp giữ nhịp chỉ đọc:
     * 1) Gửi gói Heartbeat (5A 5A 4B B4 05) để đánh thức ECU mà không tác động bất kỳ map nào.
     * 2) Nếu đã nhận khung 0xA1 từ ECU hoặc sau nhịp khởi động, gửi gói giữ nhịp đúng với mapMode hiện hành.
     */
    private fun startReadOnlyPollingLoop(gatt: BluetoothGatt) {
        pollJob?.cancel()
        pollJob = scope.launch {
            // Đánh thức nhẹ bằng Heartbeat
            repeat(3) {
                if (!isActive) return@launch
                writeBytes(gatt, DnTuningPacketParser.CMD_HEARTBEAT)
                delay(350L)
                if (_telemetryState.value.framesReceived > 0L) return@repeat
            }

            // Gửi giữ nhịp đọc sensor liên tục ~4Hz (giữ nguyên map hiện tại của ECU)
            while (isActive && _telemetryState.value.status == ObdConnectionStatus.CONNECTED) {
                val currentMap = _telemetryState.value.activeMapMode ?: 1
                writeBytes(gatt, DnTuningPacketParser.buildReadOnlyPollCommand(currentMap))
                delay(250L)
            }
        }
    }

    private fun handleIncomingBleBytes(chunk: ByteArray) {
        if (chunk.isEmpty()) return
        val combined = ByteArray(rxBuffer.size + chunk.size)
        System.arraycopy(rxBuffer, 0, combined, 0, rxBuffer.size)
        System.arraycopy(chunk, 0, combined, rxBuffer.size, chunk.size)

        val extracted = DnTuningPacketParser.extractSensorFrames(combined)
        rxBuffer = extracted.remainingBuffer

        val cfg = _config.value
        for (frame in extracted.frames) {
            val parsed = DnTuningPacketParser.parseSensorFrame(frame, cfg) ?: continue
            applyParsedFrame(parsed, isDemo = false)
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
        pollJob?.cancel()
        pollJob = null
        writeCharacteristic = null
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
            up.contains("ECU") || up.contains("ESP") || up.contains("UART")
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
