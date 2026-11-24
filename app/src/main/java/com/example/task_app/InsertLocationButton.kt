package com.example.task_app

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.RequiresPermission
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import androidx.core.locationbutton.compose.LocationButton
import androidx.core.locationbutton.compose.LocationButtonTextType
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private val LOCATION_TIMEOUT = 20.seconds
private val GEOCODING_TIMEOUT = 5.seconds
private const val MAX_LOCATION_ACCURACY_METERS = 100f

@Composable
internal fun InsertLocationButton(
    document: EditorDocument?,
    editorInput: EditorInput,
    enabled: Boolean,
    colors: IconButtonColors,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val canInsert = rememberUpdatedState(enabled)
    var showPermission by remember { mutableStateOf(false) }
    var locationJob by remember { mutableStateOf<Job?>(null) }

    fun notify(message: Int) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    // LocationButton supplies the result of Android's session-scoped precise permission request.
    @SuppressLint("MissingPermission")
    fun onPermissionResult(granted: Boolean) {
        if (!showPermission) return
        showPermission = false
        if (!granted) {
            notify(R.string.vault_editor_location_permission_denied)
            return
        }
        if (document == null || editorInput.readyDocument != document || !canInsert.value || locationJob != null) return

        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val location = try {
                    withTimeoutOrNull(LOCATION_TIMEOUT) { context.currentPreciseLocation() }
                } catch (_: SecurityException) {
                    notify(R.string.vault_editor_location_permission_denied)
                    return@launch
                }
                if (!canInsert.value || editorInput.readyDocument != document) return@launch
                if (location == null) {
                    notify(R.string.vault_editor_location_unavailable)
                    return@launch
                }

                val address = withTimeoutOrNull(GEOCODING_TIMEOUT) {
                    context.findAddress(location)
                }
                if (!canInsert.value || editorInput.readyDocument != document) return@launch

                val url = "https://www.google.com/maps?q=${location.latitude},${location.longitude}"
                val text = address?.let { "$it $url" } ?: url
                if (!editorInput.insertText(document, text)) {
                    notify(R.string.vault_editor_location_insert_failed)
                }
            } finally {
                locationJob = null
            }
        }
        locationJob = job
        job.start()
    }

    val locating = locationJob != null
    EditorCommand(
        icon = R.drawable.ic_vault_editor_map_pin,
        label = if (locating) R.string.vault_editor_cancel_location else R.string.vault_editor_insert_location,
        enabled = locating || (enabled && document != null && editorInput.readyDocument == document && !showPermission),
        colors = colors,
        loading = locating,
        onClick = {
            val pending = locationJob
            if (pending != null) pending.cancel() else showPermission = true
        },
    )

    if (showPermission) {
        AlertDialog(
            onDismissRequest = { showPermission = false },
            title = { Text(stringResource(R.string.vault_editor_insert_location)) },
            confirmButton = {
                val label = stringResource(R.string.vault_editor_insert_location)
                LocationButton(
                    modifier = Modifier.size(48.dp).semantics { contentDescription = label },
                    textType = LocationButtonTextType.None,
                    onError = {
                        if (showPermission) {
                            showPermission = false
                            notify(R.string.vault_editor_location_button_unavailable)
                        }
                    },
                    onPermissionResult = ::onPermissionResult,
                )
            },
            dismissButton = {
                TextButton(onClick = { showPermission = false }) {
                    Text(stringResource(R.string.vault_cancel))
                }
            },
        )
    }
}

private suspend fun Context.findAddress(location: Location): String? {
    if (!Geocoder.isPresent()) return null
    val geocoder = Geocoder(this, Locale.JAPAN)
    val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        suspendCancellableCoroutine<Address?> { continuation ->
            geocoder.getFromLocation(
                location.latitude,
                location.longitude,
                1,
                object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        continuation.resume(addresses.firstOrNull())
                    }

                    override fun onError(errorMessage: String?) {
                        continuation.resume(null)
                    }
                },
            )
        }
    } else {
        try {
            runInterruptible(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
            }
        } catch (_: IOException) {
            null
        }
    }
    return address?.displayAddress()
}

private fun Address.displayAddress(): String? {
    val addressLines = (0..maxAddressLineIndex).mapNotNull { getAddressLine(it) }
    val formattedAddress = addressLines.joinToString(" ").trim()
    if (formattedAddress.isNotEmpty()) return formattedAddress

    val addressParts = listOf(
        adminArea,
        subAdminArea,
        locality,
        subLocality,
        thoroughfare,
        subThoroughfare,
        premises,
    )
    val orderedParts = if (countryCode == "JP") addressParts else addressParts.asReversed()
    return orderedParts.filterNotNull()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .joinToString(" ")
        .ifEmpty { null }
}

@RequiresPermission(ACCESS_FINE_LOCATION)
private suspend fun Context.currentPreciseLocation(): Location? {
    val manager = getSystemService(LocationManager::class.java) ?: return null
    val providers = manager.getProviders(true).filter {
        it == LocationManager.GPS_PROVIDER ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it == LocationManager.FUSED_PROVIDER)
    }
    if (providers.isEmpty()) return null

    val startedAt = SystemClock.elapsedRealtimeNanos()
    val request = LocationRequestCompat.Builder(1_000L)
        .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
        .build()
    return callbackFlow {
        val listener = LocationListenerCompat { location ->
            if (location.elapsedRealtimeNanos >= startedAt && location.hasAccuracy() &&
                location.accuracy <= MAX_LOCATION_ACCURACY_METERS
            ) {
                trySend(location)
            }
        }
        try {
            for (provider in providers) {
                LocationManagerCompat.requestLocationUpdates(manager, provider, request, mainExecutor, listener)
            }
            awaitClose()
        } finally {
            LocationManagerCompat.removeUpdates(manager, listener)
        }
    }.first()
}
