package dev.projectx.arcade

import android.Manifest.permission.BLUETOOTH_ADVERTISE
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.*

/** Both phones can offer a short pairing window. Some vendors close it immediately. */
internal class BluetoothVisibility(private val owner: ComponentActivity, private val result: (Int) -> Unit) {
    private val permission = owner.registerForActivityResult(RequestPermission()) {
        if (it) request() else result(0)
    }
    private val discover = owner.registerForActivityResult(StartActivityForResult()) {
        result(it.resultCode.coerceAtLeast(0))
    }

    fun request() {
        try {
            if (Build.VERSION.SDK_INT >= 31 &&
                owner.checkSelfPermission(BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
                permission.launch(BLUETOOTH_ADVERTISE)
            } else {
                discover.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120))
            }
        } catch (_: RuntimeException) {
            result(0)
        }
    }
}
