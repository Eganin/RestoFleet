package ru.restofleet.agent.presentation.setup.scan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import ru.restofleet.agent.domain.port.QrCodeReader
import ru.restofleet.agent.presentation.R
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Экран сканирования QR провижининга (FR-AG-11, реш. 624): разрешение `CAMERA` запрашивается только здесь; без него
 * — подсказка ввести адрес и код вручную. Первый прочитанный QR уходит в [onResult] на главном потоке.
 */
@Composable
fun QrScanner(reader: QrCodeReader, onResult: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasCamera(context)) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    Column {
        Text(stringResource(R.string.setup_scan_hint), style = MaterialTheme.typography.bodyMedium)
        when {
            granted -> CameraPreview(reader, onResult)
            asked -> Text(stringResource(R.string.setup_scan_no_camera), color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.setup_scan_cancel)) }
    }
}

@Composable
private fun CameraPreview(reader: QrCodeReader, onResult: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(onResult)
    val executor = remember { Executors.newSingleThreadExecutor() }
    AndroidView(
        factory = { ctx ->
            PreviewView(ctx).also { view ->
                bindCamera(ctx, owner, view, executor, reader) { text -> view.post { latest(text) } }
            }
        },
        modifier = Modifier.fillMaxWidth().height(PREVIEW_HEIGHT_DP.dp),
    )
    DisposableEffect(Unit) {
        onDispose {
            ProcessCameraProvider.getInstance(context).addListener(
                { ProcessCameraProvider.getInstance(context).get().unbindAll() },
                ContextCompat.getMainExecutor(context),
            )
            executor.shutdown()
        }
    }
}

private fun bindCamera(
    context: Context,
    owner: LifecycleOwner,
    view: PreviewView,
    executor: ExecutorService,
    reader: QrCodeReader,
    onResult: (String) -> Unit,
) {
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener(
        {
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(executor, QrAnalyzer(reader, onResult)) }
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        },
        ContextCompat.getMainExecutor(context),
    )
}

private fun hasCamera(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private const val PREVIEW_HEIGHT_DP = 320
