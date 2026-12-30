package com.grocery.pricetracker.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.grocery.pricetracker.R
import com.grocery.pricetracker.domain.productKeywords
import com.grocery.pricetracker.ocr.Recognizer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Same barcode must appear on this many frames before it is accepted. */
private const val BARCODE_FRAMES = 3

/** Preview across the top. Barcodes are read continuously. A tap reads the words on one frame. */
@Composable
fun PackScan(
    vm: AppViewModel,
    onWords: (List<String>) -> Unit,
    onSearch: () -> Unit,
    onClose: () -> Unit,
    onOpenProduct: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    var torch by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var looked by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf<List<String>>(emptyList()) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var result by remember { mutableStateOf<ScanResult?>(null) }
    var lookingUp by remember { mutableStateOf(false) }
    val capture = remember { AtomicBoolean(false) }
    val barcodeGate = remember { ConsecutiveBarcode(BARCODE_FRAMES) }

    fun choose(next: Set<String>) {
        picked = next
        onWords(next.toList())
    }

    fun acceptBarcode(code: String) {
        if (lookingUp || result != null) return
        lookingUp = true
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        scope.launch {
            try {
                val found = vm.repo.lookupBarcode(code)
                result = if (found != null) ScanResult.Found(found) else ScanResult.NotFound(code)
            } finally {
                lookingUp = false
            }
        }
    }

    LaunchedEffect(busy) {
        if (!busy) return@LaunchedEffect
        delay(4000)
        if (busy) {
            capture.set(false)
            busy = false
            looked = true
        }
    }

    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxSize()) {
            if (!granted) {
                Column(
                    Modifier.fillMaxWidth().weight(1f).padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.camera_needed_scan))
                    Spacer(Modifier.size(12.dp))
                    Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) {
                        Text(stringResource(R.string.grant))
                    }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
                    PackCamera(
                        torch = torch,
                        capture = capture,
                        barcodePaused = result != null || lookingUp,
                        onLines = { lines ->
                            looked = true
                            busy = false
                            words = (words + productKeywords(lines)).distinct()
                        },
                        onBarcode = { code ->
                            val accepted = barcodeGate.offer(code) ?: return@PackCamera
                            acceptBarcode(accepted)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier.align(Alignment.Center)
                            .padding(bottom = 36.dp)
                            .size(280.dp, 160.dp)
                            .border(2.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(12.dp)),
                    )
                    if (result == null) {
                        Text(
                            stringResource(if (looked && words.isEmpty()) R.string.pack_none else R.string.pack_tap),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp),
                        )
                        Box(
                            Modifier.fillMaxSize().clickable(enabled = !busy && !lookingUp) {
                                busy = true
                                capture.set(true)
                            },
                        )
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.align(Alignment.TopStart).statusBarsPadding(),
                    ) {
                        Icon(Icons.Default.Close, stringResource(R.string.close), tint = Color.White)
                    }
                    IconButton(
                        onClick = { torch = !torch },
                        modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding(),
                    ) {
                        Icon(
                            if (torch) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            stringResource(R.string.torch),
                            tint = Color.White,
                        )
                    }
                    if (busy || lookingUp) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
                    }
                }
            }
            if (result == null && words.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    words.forEach { word ->
                        FilterChip(
                            selected = word in picked,
                            onClick = { choose(if (word in picked) picked - word else picked + word) },
                            label = { Text(word.uppercase(), fontWeight = FontWeight.SemiBold) },
                        )
                    }
                }
            }
            if (result == null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            words = emptyList()
                            looked = false
                            choose(emptySet())
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.pack_clear)) }
                    Button(onClick = onSearch, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.pack_search))
                    }
                }
            }
        }
        result?.let { r ->
            ScanResultSheet(
                vm = vm,
                result = r,
                onContinue = {
                    result = null
                    barcodeGate.reset()
                },
                onOpenProduct = { id ->
                    onClose()
                    onOpenProduct(id)
                },
                onResult = { result = it },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** Counts consecutive frames that report the same barcode. */
internal class ConsecutiveBarcode(private val needed: Int) {
    private var last: String? = null
    private var count = 0
    private var fired = false

    fun offer(code: String?): String? {
        if (code.isNullOrBlank()) {
            reset()
            return null
        }
        if (code == last) count++ else {
            last = code
            count = 1
            fired = false
        }
        if (count < needed || fired) return null
        fired = true
        return code
    }

    fun reset() {
        last = null
        count = 0
        fired = false
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun PackCamera(
    torch: Boolean,
    capture: AtomicBoolean,
    barcodePaused: Boolean,
    onLines: (List<String>) -> Unit,
    onBarcode: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val main = remember { ContextCompat.getMainExecutor(context) }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val onLinesState = rememberUpdatedState(onLines)
    val onBarcodeState = rememberUpdatedState(onBarcode)
    val pausedState = rememberUpdatedState(barcodePaused)

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val scanner = BarcodeScanning.getClient(Recognizer.barcodeOptions)
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            val p = future.get()
            provider = p
            val photoRatio = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val preview = Preview.Builder().setResolutionSelector(photoRatio).build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(photoRatio)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { proxy ->
                val media = proxy.image
                if (media == null) {
                    proxy.close()
                    return@setAnalyzer
                }
                val input = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
                val pending = AtomicInteger(1)
                fun done() {
                    if (pending.decrementAndGet() == 0) proxy.close()
                }
                if (!pausedState.value) {
                    pending.incrementAndGet()
                    scanner.process(input)
                        .addOnSuccessListener { codes ->
                            val value = codes.firstNotNullOfOrNull { it.rawValue?.takeIf(String::isNotBlank) }
                            main.execute { onBarcodeState.value(value) }
                        }
                        .addOnCompleteListener { done() }
                }
                if (capture.compareAndSet(true, false)) {
                    pending.incrementAndGet()
                    Recognizer.recognizeLines(
                        input,
                        { lines -> main.execute { onLinesState.value(lines) } },
                        { done() },
                    )
                }
                done()
            }
            try {
                p.unbindAll()
                camera = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (_: Exception) {
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            provider?.unbindAll()
            scanner.close()
            executor.shutdown()
        }
    }
    LaunchedEffect(camera, torch) {
        camera?.let { if (it.cameraInfo.hasFlashUnit()) it.cameraControl.enableTorch(torch) }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}
