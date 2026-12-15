package com.grocery.pricetracker.ui

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.grocery.pricetracker.R
import com.grocery.pricetracker.domain.productKeywords
import com.grocery.pricetracker.ocr.Recognizer
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Preview across the top. A tap reads one frame. Picked words fill the search box underneath. */
@Composable
fun PackScan(
    onWords: (List<String>) -> Unit,
    onSearch: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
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
    val capture = remember { AtomicBoolean(false) }

    fun choose(next: Set<String>) {
        picked = next
        onWords(next.toList())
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

    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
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
                    onLines = { lines ->
                        looked = true
                        busy = false
                        words = (words + productKeywords(lines)).distinct()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                Text(
                    stringResource(if (looked && words.isEmpty()) R.string.pack_none else R.string.pack_tap),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp),
                )
                Box(
                    Modifier.fillMaxSize().clickable(enabled = !busy) {
                        busy = true
                        capture.set(true)
                    },
                )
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
                if (busy) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
                }
            }
        }
        if (words.isNotEmpty()) {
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

@OptIn(ExperimentalGetImage::class)
@Composable
private fun PackCamera(
    torch: Boolean,
    capture: AtomicBoolean,
    onLines: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val main = remember { ContextCompat.getMainExecutor(context) }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val onLinesState = androidx.compose.runtime.rememberUpdatedState(onLines)

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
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
                if (media == null || !capture.compareAndSet(true, false)) {
                    proxy.close()
                    return@setAnalyzer
                }
                val input = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
                Recognizer.recognizeLines(
                    input,
                    { lines -> main.execute { onLinesState.value(lines) } },
                    { proxy.close() },
                )
            }
            try {
                p.unbindAll()
                camera = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (_: Exception) {
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            provider?.unbindAll()
            executor.shutdown()
        }
    }
    LaunchedEffect(camera, torch) {
        camera?.let { if (it.cameraInfo.hasFlashUnit()) it.cameraControl.enableTorch(torch) }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}
