package com.lisitede.preset.android.app.pages

import android.Manifest
import android.content.Context
import android.graphics.Typeface
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.lisitede.preset.android.permission.PermissionController
import com.lisitede.preset.android.deviceinfo.AppInfoRepository
import com.lisitede.preset.android.deviceinfo.DeviceInfoEntry
import com.lisitede.preset.android.deviceinfo.DeviceInfoRepository
import com.lisitede.preset.android.app.App
import com.lisitede.preset.android.app.R
import com.lisitede.preset.android.app.dialog.DetailInfoDialogData
import com.lisitede.preset.android.app.dialog.DetailInfoDialogRenderer
import com.therouter.router.Route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.text.DateFormat
import java.util.Date
import kotlin.coroutines.resume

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
    private val locationJobs = mutableMapOf<Int, Job>()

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

        bindLocationPair(
            view, LocationManager.FUSED_PROVIDER,
            R.id.readFusedLocationButton, R.id.fusedLocationResult,
            R.id.readFusedFineLocationButton, R.id.fusedFineLocationResult,
            ::readCurrentLocation
        )
        bindLocationPair(
            view, LocationManager.FUSED_PROVIDER,
            R.id.readFusedLastKnownLocationButton, R.id.fusedLastKnownLocationResult,
            R.id.readFusedLastKnownFineLocationButton, R.id.fusedLastKnownFineLocationResult,
            ::readLastKnownLocation
        )
        bindLocationPair(
            view, LocationManager.NETWORK_PROVIDER,
            R.id.readNetworkLocationButton, R.id.networkLocationResult,
            R.id.readNetworkFineLocationButton, R.id.networkFineLocationResult,
            ::readCurrentLocation
        )
        bindLocationPair(
            view, LocationManager.NETWORK_PROVIDER,
            R.id.readNetworkLastKnownLocationButton, R.id.networkLastKnownLocationResult,
            R.id.readNetworkLastKnownFineLocationButton, R.id.networkLastKnownFineLocationResult,
            ::readLastKnownLocation
        )
    }

    private fun bindLocationPair(
        root: View,
        provider: String,
        coarseButtonId: Int,
        coarseResultId: Int,
        fineButtonId: Int,
        fineResultId: Int,
        read: (Button, TextView, String) -> Unit
    ) {
        fun bind(buttonId: Int, resultId: Int, permission: String) {
            val button = root.findViewById<Button>(buttonId)
            val result = root.findViewById<TextView>(resultId)
            button.setOnClickListener {
                result.visibility = View.VISIBLE
                if (provider == LocationManager.FUSED_PROVIDER && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    result.setText(R.string.location_fused_unsupported)
                    return@setOnClickListener
                }

                button.isEnabled = false
                result.setText(R.string.location_requesting_permission)
                permissionController.request(
                    activity = requireActivity(),
                    permissions = arrayOf(permission),
                    onGranted = {
                        if (view === root) {
                            if (viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                                read(button, result, provider)
                            } else {
                                result.setText(R.string.location_cancelled)
                                button.isEnabled = true
                            }
                        }
                    },
                    onDenied = { reasons ->
                        if (view === root) {
                            result.setText(when (reasons.single().reason) {
                                "DENIED" -> R.string.location_permission_denied
                                "REQUEST_IN_PROGRESS" -> R.string.location_permission_busy
                                else -> R.string.location_permission_failed
                            })
                            button.isEnabled = true
                        }
                    }
                )
            }
        }

        // 按钮指定本次操作要求的权限，Location 没有标记返回坐标的授权级别。
        bind(coarseButtonId, coarseResultId, "LOCATION.COARSE.WHEN_IN_USE")
        bind(fineButtonId, fineResultId, "LOCATION.FINE.WHEN_IN_USE")
    }

    private fun readCurrentLocation(button: Button, result: TextView, provider: String) {
        val context = button.context.applicationContext
        locationJobs[button.id]?.cancel()
        locationJobs[button.id] = viewLifecycleOwner.lifecycleScope.launch {
            result.setText(R.string.location_reading)
            try {
                val manager = context.getSystemService(LocationManager::class.java)
                if (manager == null) {
                    result.setText(R.string.location_unavailable)
                    return@launch
                }
                if (!LocationManagerCompat.isLocationEnabled(manager)) {
                    result.setText(R.string.location_disabled)
                    return@launch
                }
                if (provider !in manager.allProviders) {
                    result.text = getString(R.string.location_provider_missing, provider)
                    return@launch
                }
                if (!manager.isProviderEnabled(provider)) {
                    result.text = getString(R.string.location_provider_disabled, provider)
                    return@launch
                }

                val location = withTimeout(LOCATION_WATCHDOG_MS) {
                    awaitLocation(context, manager, provider)
                }
                if (location == null) {
                    result.text = getString(R.string.location_provider_no_result, provider)
                } else {
                    showLocationResult(result, location, provider, "getCurrentLocation")
                }
            } catch (exception: TimeoutCancellationException) {
                result.text = getString(R.string.location_timeout, provider, LOCATION_WATCHDOG_MS / 1000)
            } catch (exception: CancellationException) {
                result.setText(R.string.location_cancelled)
                throw exception
            } catch (exception: SecurityException) {
                result.setText(R.string.location_access_denied)
            } catch (exception: Exception) {
                result.setText(R.string.location_read_failed)
            } finally {
                button.isEnabled = true
            }
        }
    }

    private fun readLastKnownLocation(button: Button, result: TextView, provider: String) {
        val context = button.context.applicationContext
        result.setText(R.string.location_last_known_reading)
        try {
            val manager = context.getSystemService(LocationManager::class.java)
            if (manager == null) {
                result.setText(R.string.location_manager_unavailable)
                return
            }
            if (provider !in manager.allProviders) {
                result.text = getString(R.string.location_provider_missing, provider)
                return
            }
            val location = manager.getLastKnownLocation(provider)
            if (location == null) {
                result.text = getString(R.string.location_last_known_empty, provider)
            } else {
                showLocationResult(result, location, provider, "getLastKnownLocation")
            }
        } catch (exception: SecurityException) {
            result.setText(R.string.location_access_denied)
        } catch (exception: Exception) {
            result.setText(R.string.location_read_failed)
        } finally {
            button.isEnabled = true
        }
    }

    private fun showLocationResult(result: TextView, location: Location, provider: String, operation: String) {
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
            provider,
            operation,
            ageSeconds
        )
    }

    @RequiresPermission(anyOf = [Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION])
    private suspend fun awaitLocation(
        context: Context,
        manager: LocationManager,
        provider: String
    ): Location? = suspendCancellableCoroutine { continuation ->
        val cancellationSignal = CancellationSignal()
        continuation.invokeOnCancellation { cancellationSignal.cancel() }
        LocationManagerCompat.getCurrentLocation(
            manager,
            provider,
            cancellationSignal,
            ContextCompat.getMainExecutor(context)
        ) { location ->
            if (continuation.isActive) continuation.resume(location)
        }
    }

    override fun onStop() {
        locationJobs.values.forEach { it.cancel() }
        locationJobs.clear()
        super.onStop()
    }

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
