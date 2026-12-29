package com.lisitede.preset.preset.pages

import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.provider.Telephony
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.lisitede.preset.deviceinfo.AppInfoRepository
import com.lisitede.preset.deviceinfo.DeviceIdentityRepository
import com.lisitede.preset.deviceinfo.DeviceInfoEntry
import com.lisitede.preset.deviceinfo.DeviceInfoRepository
import com.lisitede.preset.android.permission.PermissionController
import com.lisitede.preset.android.permission.PermissionFailureReason
import com.lisitede.preset.preset.App
import com.lisitede.preset.preset.R
import com.lisitede.preset.preset.dialog.DetailInfoDialogData
import com.lisitede.preset.preset.dialog.DetailInfoDialogRenderer
import com.therouter.router.Route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private data class DisplayItem(
    val title: String,
    val content: String,
    val isSection: Boolean = false
)

@Route(path = "/main/detail")
class DetailPageFragment : Fragment() {

    private companion object {
        // AOSP Android 13 caps getCurrentLocation at 30 seconds. Allow its callback
        // to complete before the page's independent watchdog cancels the request.
        const val LOCATION_WATCHDOG_MS = 35_000L
    }

    private val permissionController = PermissionController()
    private val locationJobs = mutableMapOf<LocationPanel, Job>()
    private val locationTraces = mutableMapOf<LocationPanel, LocationTrace>()

    private enum class LocationPanel(
        val provider: String,
        val operation: String,
        val buttonId: Int,
        val resultId: Int,
        val copyLogId: Int,
        val logId: Int
    ) {
        FUSED_CURRENT(LocationManager.FUSED_PROVIDER, "getCurrentLocation",
            R.id.readFusedLocationButton, R.id.fusedLocationResult,
            R.id.copyFusedLocationLogButton, R.id.fusedLocationLog),
        FUSED_LAST_KNOWN(LocationManager.FUSED_PROVIDER, "getLastKnownLocation",
            R.id.readFusedLastKnownLocationButton, R.id.fusedLastKnownLocationResult,
            R.id.copyFusedLastKnownLocationLogButton, R.id.fusedLastKnownLocationLog),
        NETWORK_CURRENT(LocationManager.NETWORK_PROVIDER, "getCurrentLocation",
            R.id.readNetworkLocationButton, R.id.networkLocationResult,
            R.id.copyNetworkLocationLogButton, R.id.networkLocationLog),
        NETWORK_LAST_KNOWN(LocationManager.NETWORK_PROVIDER, "getLastKnownLocation",
            R.id.readNetworkLastKnownLocationButton, R.id.networkLastKnownLocationResult,
            R.id.copyNetworkLastKnownLocationLogButton, R.id.networkLastKnownLocationLog)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.page_detail, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val app = requireContext().applicationContext as App
        val identityRepo = app.deviceIdentityRepository
        val deviceInfoRepo = app.deviceInfoRepository
        val appInfoRepo = AppInfoRepository(requireContext())

        val items = buildDisplayItems(deviceInfoRepo)

        val container = view.findViewById<LinearLayout>(R.id.detailList)
        items.forEach { item ->
            if (item.isSection) {
                container.addView(buildSectionTitle(item.title))
            } else {
                container.addView(buildTitle(item.title))
                container.addView(buildContent(item.content))
            }
        }

        view.findViewById<Button>(R.id.backButton).setOnClickListener {
            findNavController().popBackStack()
        }

        view.findViewById<Button>(R.id.showDetailInfoDialogButton).setOnClickListener {
            val dialogData = DetailInfoDialogData(
                appInfo = appInfoRepo.getAppInfo().toList(),
                identityInfo = identityRepo.getIdentity().toList()
            )
            DetailInfoDialogRenderer(dialogData).show()
        }

        view.findViewById<Button>(R.id.readSmsButton).setOnClickListener {
            requestAndReadSms(view)
        }
        bindLocationPanel(view, LocationPanel.FUSED_CURRENT) {
            requestAndReadCurrentLocation(view, LocationPanel.FUSED_CURRENT)
        }
        bindLocationPanel(view, LocationPanel.FUSED_LAST_KNOWN) {
            requestAndReadLastKnownLocation(view, LocationPanel.FUSED_LAST_KNOWN)
        }
        bindLocationPanel(view, LocationPanel.NETWORK_CURRENT) {
            requestAndReadCurrentLocation(view, LocationPanel.NETWORK_CURRENT)
        }
        bindLocationPanel(view, LocationPanel.NETWORK_LAST_KNOWN) {
            requestAndReadLastKnownLocation(view, LocationPanel.NETWORK_LAST_KNOWN)
        }
    }

    private fun bindLocationPanel(root: View, panel: LocationPanel, onRead: () -> Unit) {
        root.findViewById<Button>(panel.buttonId).setOnClickListener { onRead() }
        root.findViewById<Button>(panel.copyLogId).setOnClickListener {
            val text = locationTraces[panel]?.text.orEmpty()
            if (text.isNotEmpty()) {
                requireContext().getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("${panel.provider}/${panel.operation}", text))
                Toast.makeText(requireContext(), R.string.location_log_copied, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun requestAndReadCurrentLocation(root: View, panel: LocationPanel) {
        requestLocationPermission(root, panel) { trace ->
            readCurrentLocation(root, panel, trace)
        }
    }

    private fun requestAndReadLastKnownLocation(root: View, panel: LocationPanel) {
        requestLocationPermission(root, panel) { trace ->
            readLastKnownLocation(root, panel, trace)
        }
    }

    private fun requestLocationPermission(
        root: View,
        panel: LocationPanel,
        onAuthorized: (LocationTrace) -> Unit
    ) {
        val button = root.findViewById<Button>(panel.buttonId)
        val result = root.findViewById<TextView>(panel.resultId)
        button.isEnabled = false
        result.visibility = View.VISIBLE
        result.setText(R.string.location_requesting_permission)
        val trace = LocationTrace(root.findViewById(panel.logId))
        locationTraces[panel] = trace
        root.findViewById<Button>(panel.copyLogId).visibility = View.VISIBLE
        val context = root.context.applicationContext
        trace.append("request.start time=${Date()} package=${context.packageName} requestedProvider=${panel.provider} operation=${panel.operation}")
        trace.append("device manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} " +
            "android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} targetSdk=${context.applicationInfo.targetSdkVersion}")
        trace.append("config permission=COARSE only; provider=${panel.provider}; operation=${panel.operation}; " +
            "single explicit request; coordinates excluded from logs")
        if (panel.provider == LocationManager.FUSED_PROVIDER && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            trace.append("request.skipped reason=fused_requires_api31 sdk=${Build.VERSION.SDK_INT}")
            result.setText(R.string.location_fused_unsupported)
            button.isEnabled = true
            return
        }
        logLocationState(context, trace, "beforePermission", panel.provider)
        trace.append("permission.request")

        permissionController.request(
            activity = requireActivity(),
            permissions = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION),
            onSuccess = {
                trace.append("permission.onSuccess sameView=${view === root} ${locationLifecycleState()}")
                if (view === root) {
                    if (viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        onAuthorized(trace)
                    } else {
                        trace.append("request.skipped reason=page_not_started")
                        result.setText(R.string.location_cancelled)
                        button.isEnabled = true
                    }
                }
            },
            onFailure = { failure ->
                trace.append("permission.onFailure reason=${failure.reason} denied=${failure.permissions} " +
                    "doNotAskAgain=${failure.doNotAskAgain} sameView=${view === root} ${locationLifecycleState()}")
                if (view === root) {
                    result.setText(when {
                        failure.doNotAskAgain -> R.string.location_permission_blocked
                        failure.reason == PermissionFailureReason.DENIED -> R.string.location_permission_denied
                        failure.reason == PermissionFailureReason.REQUEST_IN_PROGRESS -> R.string.location_permission_busy
                        else -> R.string.location_permission_failed
                    })
                    button.isEnabled = true
                }
            }
        )
    }

    private fun readCurrentLocation(root: View, panel: LocationPanel, trace: LocationTrace) {
        val button = root.findViewById<Button>(panel.buttonId)
        val result = root.findViewById<TextView>(panel.resultId)
        val context = root.context.applicationContext
        locationJobs[panel]?.cancel()
        locationJobs[panel] = viewLifecycleOwner.lifecycleScope.launch {
            result.setText(R.string.location_reading)
            try {
                logLocationState(context, trace, "beforeLocation", panel.provider)
                val manager = context.getSystemService(LocationManager::class.java)
                if (manager == null) {
                    trace.append("location.unavailable reason=manager_null")
                    result.setText(R.string.location_unavailable)
                    return@launch
                }
                if (!LocationManagerCompat.isLocationEnabled(manager)) {
                    trace.append("location.skipped reason=system_location_disabled")
                    result.setText(R.string.location_disabled)
                    return@launch
                }

                val provider = panel.provider
                if (provider !in manager.allProviders) {
                    trace.append("location.skipped provider=$provider reason=provider_missing")
                    result.text = getString(R.string.location_provider_missing, provider)
                    return@launch
                }
                if (!manager.isProviderEnabled(provider)) {
                    trace.append("location.skipped provider=$provider reason=provider_disabled")
                    result.text = getString(R.string.location_provider_disabled, provider)
                    return@launch
                }

                trace.append("location.begin provider=$provider appWatchdogMs=$LOCATION_WATCHDOG_MS thread=${Thread.currentThread().name}")
                val location = withTimeout(LOCATION_WATCHDOG_MS) {
                    awaitLocation(context, manager, provider, trace)
                }
                if (location == null) {
                    trace.append("location.result provider=$provider null=true origin=provider_callback")
                    result.text = getString(R.string.location_provider_no_result, provider)
                } else {
                    trace.append("location.result ${locationSummary(location)}")
                    showLocationResult(result, location, panel)
                }
            } catch (exception: TimeoutCancellationException) {
                trace.append("location.app_watchdog_timeout provider=${panel.provider} " +
                    "${exception.javaClass.simpleName}: ${exception.message}")
                logLocationState(context, trace, "afterTimeout", panel.provider)
                result.text = getString(R.string.location_timeout, panel.provider, LOCATION_WATCHDOG_MS / 1000)
            } catch (exception: CancellationException) {
                trace.append("location.cancelled ${exception.javaClass.simpleName}: ${exception.message} ${locationLifecycleState()}")
                if (view === root) result.setText(R.string.location_cancelled)
                throw exception
            } catch (exception: SecurityException) {
                trace.error("location.securityException", exception)
                logLocationState(context, trace, "afterSecurityException", panel.provider)
                result.setText(R.string.location_access_denied)
            } catch (exception: Exception) {
                trace.error("location.exception", exception)
                result.setText(R.string.location_read_failed)
            } finally {
                button.isEnabled = true
                trace.append("request.complete ${locationLifecycleState()}")
            }
        }
    }

    private fun readLastKnownLocation(root: View, panel: LocationPanel, trace: LocationTrace) {
        val button = root.findViewById<Button>(panel.buttonId)
        val result = root.findViewById<TextView>(panel.resultId)
        val context = root.context.applicationContext
        result.setText(R.string.location_last_known_reading)
        try {
            logLocationState(context, trace, "beforeLastKnownLocation", panel.provider)
            val manager = context.getSystemService(LocationManager::class.java)
            if (manager == null) {
                result.setText(R.string.location_manager_unavailable)
                trace.append("lastKnown.skipped reason=manager_null")
                return
            }
            if (panel.provider !in manager.allProviders) {
                result.text = getString(R.string.location_provider_missing, panel.provider)
                trace.append("lastKnown.skipped provider=${panel.provider} reason=provider_missing")
                return
            }

            val started = SystemClock.elapsedRealtime()
            trace.append("lastKnown.read provider=${panel.provider} api=LocationManager.getLastKnownLocation " +
                "ageFilter=none thread=${Thread.currentThread().name}")
            val location = manager.getLastKnownLocation(panel.provider)
            trace.append("lastKnown.return elapsedMs=${SystemClock.elapsedRealtime() - started} " +
                "result=${location?.let(::locationSummary) ?: "null"}")
            if (location == null) {
                result.text = getString(R.string.location_last_known_empty, panel.provider)
            } else {
                showLocationResult(result, location, panel)
            }
        } catch (exception: SecurityException) {
            trace.error("lastKnown.securityException", exception)
            result.setText(R.string.location_access_denied)
        } catch (exception: Exception) {
            trace.error("lastKnown.exception", exception)
            result.setText(R.string.location_read_failed)
        } finally {
            button.isEnabled = true
            trace.append("lastKnown.complete ${locationLifecycleState()}")
        }
    }

    private fun showLocationResult(result: TextView, location: Location, panel: LocationPanel) {
        val accuracy = if (location.hasAccuracy()) {
            getString(R.string.location_accuracy_meters, location.accuracy)
        } else {
            getString(R.string.location_accuracy_unknown)
        }
        val ageSeconds = ((SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) /
            1_000_000_000L).coerceAtLeast(0L)
        result.text = getString(
            R.string.location_read_success,
            location.latitude,
            location.longitude,
            accuracy,
            DateFormat.getDateTimeInstance().format(Date(location.time)),
            location.provider.orEmpty(),
            panel.provider,
            panel.operation,
            ageSeconds
        )
    }

    private suspend fun awaitLocation(
        context: Context,
        manager: LocationManager,
        provider: String,
        trace: LocationTrace
    ): Location? = suspendCancellableCoroutine { continuation ->
        val started = SystemClock.elapsedRealtime()
        val cancellationSignal = CancellationSignal()
        val handler = Handler(Looper.getMainLooper())
        val waiting = Runnable {
            trace.append("provider.waiting provider=$provider elapsedMs=${SystemClock.elapsedRealtime() - started} " +
                "active=${continuation.isActive} ${locationLifecycleState()}")
        }
        handler.postDelayed(waiting, 10_000L)
        continuation.invokeOnCancellation { cause ->
            handler.removeCallbacks(waiting)
            trace.append("provider.cancel provider=$provider elapsedMs=${SystemClock.elapsedRealtime() - started} " +
                "cause=${cause?.javaClass?.simpleName}: ${cause?.message}")
            cancellationSignal.cancel()
        }
        try {
            trace.append("provider.request provider=$provider api=LocationManagerCompat.getCurrentLocation")
            LocationManagerCompat.getCurrentLocation(
                manager,
                provider,
                cancellationSignal,
                ContextCompat.getMainExecutor(context)
            ) { location ->
                handler.removeCallbacks(waiting)
                trace.append("provider.callback provider=$provider elapsedMs=${SystemClock.elapsedRealtime() - started} " +
                    "active=${continuation.isActive} result=${location?.let(::locationSummary) ?: "null"}")
                if (continuation.isActive) continuation.resume(location)
            }
            trace.append("provider.registered provider=$provider elapsedMs=${SystemClock.elapsedRealtime() - started}")
        } catch (exception: Exception) {
            handler.removeCallbacks(waiting)
            trace.error("provider.exception provider=$provider", exception)
            if (continuation.isActive) continuation.resumeWithException(exception)
        }
    }

    override fun onStop() {
        locationTraces.forEach { (panel, trace) ->
            trace.append("lifecycle.onStop provider=${panel.provider} jobActive=${locationJobs[panel]?.isActive}; cancel request")
        }
        locationJobs.values.forEach { it.cancel() }
        super.onStop()
    }

    override fun onDestroyView() {
        locationTraces.forEach { (panel, trace) ->
            trace.append("lifecycle.onDestroyView provider=${panel.provider} jobActive=${locationJobs[panel]?.isActive}")
        }
        locationJobs.values.forEach { it.cancel() }
        locationJobs.clear()
        locationTraces.clear()
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        locationTraces.values.forEach { it.append("lifecycle.onResume ${locationLifecycleState()}") }
    }

    override fun onPause() {
        locationTraces.forEach { (panel, trace) ->
            trace.append("lifecycle.onPause provider=${panel.provider} jobActive=${locationJobs[panel]?.isActive}")
        }
        super.onPause()
    }

    private fun locationLifecycleState(): String =
        "fragment=${lifecycle.currentState} view=${viewLifecycleOwnerLiveData.value?.lifecycle?.currentState} " +
            "activityFinishing=${activity?.isFinishing} activityDestroyed=${activity?.isDestroyed}"

    private fun locationSummary(location: Location): String {
        val ageMs = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L
        val mock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            location.isMock
        } else {
            @Suppress("DEPRECATION")
            location.isFromMockProvider
        }
        return "provider=${location.provider} ageMs=$ageMs time=${Date(location.time)} " +
            "accuracyMeters=${if (location.hasAccuracy()) location.accuracy else "unknown"} mock=$mock"
    }

    @Suppress("DEPRECATION")
    private fun logLocationState(context: Context, trace: LocationTrace, phase: String, provider: String) {
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        trace.append("$phase permissions coarse=$coarse fine=$fine uid=${Process.myUid()} ${locationLifecycleState()}")
        trace.probe("$phase.appOps") {
            val ops = context.getSystemService(AppOpsManager::class.java)
            fun mode(op: String): String {
                val value = ops?.checkOpNoThrow(op, Process.myUid(), context.packageName)
                val name = when (value) {
                    AppOpsManager.MODE_ALLOWED -> "ALLOWED"
                    AppOpsManager.MODE_IGNORED -> "IGNORED"
                    AppOpsManager.MODE_ERRORED -> "ERRORED"
                    AppOpsManager.MODE_DEFAULT -> "DEFAULT"
                    AppOpsManager.MODE_FOREGROUND -> "FOREGROUND"
                    else -> "UNKNOWN"
                }
                return "$name($value)"
            }
            "coarse=${mode(AppOpsManager.OPSTR_COARSE_LOCATION)} fine=${mode(AppOpsManager.OPSTR_FINE_LOCATION)}"
        }
        trace.probe("$phase.process") {
            val state = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(state)
            "importance=${state.importance} foreground=${state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND}"
        }
        trace.probe("$phase.power") {
            val power = context.getSystemService(PowerManager::class.java)
            "powerSave=${power?.isPowerSaveMode} batteryOptimizationExempt=${power?.isIgnoringBatteryOptimizations(context.packageName)} " +
                "locationPowerSaveMode=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) power?.locationPowerSaveMode else "unsupported"}"
        }
        trace.probe("$phase.network") {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val network = connectivity?.activeNetwork
            val caps = network?.let { connectivity.getNetworkCapabilities(it) }
            "active=${network != null} internet=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)} " +
                "validated=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)} " +
                "wifi=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)} " +
                "cellular=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)} " +
                "vpn=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)}"
        }
        trace.probe("$phase.scanning") {
            "wifiScanAlways=${Settings.Global.getInt(context.contentResolver, "wifi_scan_always_enabled", -1)} " +
                "bleScanAlways=${Settings.Global.getInt(context.contentResolver, "ble_scan_always_enabled", -1)}"
        }
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        trace.probe("$phase.location") {
            "enabled=${LocationManagerCompat.isLocationEnabled(manager)} allProviders=${manager.allProviders} " +
                "enabledProviders=${manager.getProviders(true)}"
        }
        trace.probe("$phase.provider[$provider]") {
            val exists = provider in manager.allProviders
            val properties = if (exists) manager.getProvider(provider) else null
            "exists=$exists enabled=${exists && manager.isProviderEnabled(provider)} " +
                "accuracy=${properties?.accuracy} power=${properties?.powerRequirement} " +
                "requiresNetwork=${properties?.requiresNetwork()} requiresSatellite=${properties?.requiresSatellite()}"
        }
    }

    /** Page-local diagnostics. Each click creates a separate trace; no location coordinates are logged. */
    private class LocationTrace(private val output: TextView) {
        private val requestId = System.currentTimeMillis()
        private val started = SystemClock.elapsedRealtime()
        private val buffer = StringBuilder()
        private val handler = Handler(Looper.getMainLooper())
        val text: String
            get() = synchronized(buffer) { buffer.toString() }

        init {
            output.tag = this
            output.text = ""
            output.visibility = View.VISIBLE
        }

        fun append(message: String) {
            val line = "[$requestId +${SystemClock.elapsedRealtime() - started}ms] $message"
            synchronized(buffer) { buffer.appendLine(line) }
            Log.d("LocationDemo", line)
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (output.tag === this) output.text = text
            } else {
                handler.post { if (output.tag === this) output.text = text }
            }
        }

        fun error(event: String, exception: Exception) {
            append("$event ${Log.getStackTraceString(exception)}")
        }

        fun probe(event: String, read: () -> String) {
            try {
                append("$event ${read()}")
            } catch (exception: Exception) {
                error(event, exception)
            }
        }
    }

    private fun requestAndReadSms(root: View) {
        val button = root.findViewById<Button>(R.id.readSmsButton)
        val result = root.findViewById<TextView>(R.id.smsResult)
        button.isEnabled = false
        result.visibility = View.VISIBLE
        result.setText(R.string.sms_requesting_permission)

        permissionController.request(
            activity = requireActivity(),
            permissions = arrayOf(Manifest.permission.READ_SMS),
            onSuccess = {
                if (view === root) readSms(root)
            },
            onFailure = { failure ->
                if (view === root) {
                    button.isEnabled = true
                    result.setText(when {
                        failure.doNotAskAgain -> R.string.sms_permission_blocked
                        failure.reason == PermissionFailureReason.DENIED -> R.string.sms_permission_denied
                        else -> R.string.sms_permission_failed
                    })
                }
            }
        )
    }

    private fun readSms(root: View) {
        val button = root.findViewById<Button>(R.id.readSmsButton)
        val result = root.findViewById<TextView>(R.id.smsResult)
        val appContext = root.context.applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            result.setText(R.string.sms_reading)
            try {
                val messages = querySms(appContext)
                if (messages.isEmpty()) {
                    result.setText(R.string.sms_empty)
                } else {
                    val dateFormat = DateFormat.getDateTimeInstance()
                    result.text = buildString {
                        append(getString(R.string.sms_read_success, messages.size))
                        messages.forEach { message ->
                            append("\n\n")
                            append(message.address ?: getString(R.string.sms_unknown_address))
                            append(" · ")
                            append(dateFormat.format(Date(message.dateMillis)))
                            append('\n')
                            append(message.body.orEmpty())
                        }
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: SecurityException) {
                result.setText(R.string.sms_access_denied)
            } catch (_: Exception) {
                result.setText(R.string.sms_read_failed)
            } finally {
                button.isEnabled = true
            }
        }
    }

    private suspend fun querySms(context: Context, limit: Int = 20): List<SmsMessage> =
        withContext(Dispatchers.IO) {
            require(limit in 1..100)
            val projection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE
            )
            val cursor = context.applicationContext.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC, ${Telephony.Sms._ID} DESC"
            )
            if (cursor == null) throw IOException("SMS provider is unavailable")

            cursor.use {
                val idColumn = it.getColumnIndexOrThrow(Telephony.Sms._ID)
                val addressColumn = it.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyColumn = it.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateColumn = it.getColumnIndexOrThrow(Telephony.Sms.DATE)
                buildList {
                    while (size < limit && it.moveToNext()) {
                        ensureActive()
                        add(SmsMessage(
                            id = it.getLong(idColumn),
                            address = it.getString(addressColumn),
                            body = it.getString(bodyColumn),
                            dateMillis = it.getLong(dateColumn)
                        ))
                    }
                }
            }
        }

    private data class SmsMessage(
        val id: Long,
        val address: String?,
        val body: String?,
        val dateMillis: Long
    )

    private fun buildDisplayItems(deviceInfoRepo: DeviceInfoRepository): List<DisplayItem> {
        val groups: List<Pair<String, Array<DeviceInfoEntry>>> = listOf(
            "Profile" to deviceInfoRepo.getProfile(),
            "Fingerprint" to deviceInfoRepo.getFingerprint(),
            "Risk" to deviceInfoRepo.getRisk()
        )
        return buildList {
            groups.forEach { (groupName, values) ->
                val visibleValues = values
                    .filter { entry -> entry.value.isNotEmpty() }
                if (visibleValues.isNotEmpty()) {
                    add(DisplayItem(groupName, "", isSection = true))
                    visibleValues.forEach { entry ->
                        add(DisplayItem(entry.label, entry.value))
                    }
                }
            }
        }
    }

    private fun buildTitle(text: String): TextView {
        return TextView(requireContext()).apply {
            this.text = text
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }
    }

    private fun buildSectionTitle(text: String): TextView {
        return TextView(requireContext()).apply {
            this.text = text
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(20)
                bottomMargin = dp(4)
            }
        }
    }

    private fun buildContent(text: String): TextView {
        return TextView(requireContext()).apply {
            this.text = text
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun dp(value: Int): Int {
        val density = resources.displayMetrics.density
        return (value * density + 0.5f).toInt()
    }
}
