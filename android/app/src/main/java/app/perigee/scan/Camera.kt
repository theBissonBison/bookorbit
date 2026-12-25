package app.perigee.scan

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.perigee.ui.Lu
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import app.perigee.core.Toasts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun <T> Task<T>.wait(): T = suspendCancellableCoroutine { next -> addOnSuccessListener { next.resume(it) }; addOnFailureListener { next.resumeWithException(it) } }

/** A line of text in a photo. [box] is where it is, [angle] how it is turned. */
data class Line(val text: String, val box: Rect, val angle: Float)

/** Reads photos on the phone itself. Nothing is sent anywhere. */
private val started by lazy { com.google.mlkit.common.MlKit.initialize(app.perigee.App.it) }
/** The text and barcode readers are set up the first time one is needed. */
private fun ready() { started }

object Reads {
    suspend fun text(b: Bitmap): List<Line> {
        ready(); val r = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try { r.process(InputImage.fromBitmap(b, 0)).wait().textBlocks.flatMap { it.lines }.mapNotNull { l -> l.boundingBox?.let { Line(l.text, it, l.angle) } } } finally { r.close() }
    }
    /** Spines stand on their side, so a shelf is also read turned to the left and to the right. */
    suspend fun turned(b: Bitmap): List<Line> {
        val out = ArrayList(text(b))
        for (deg in listOf(90f, -90f)) {
            val t = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg) }, true)
            for (l in text(t)) { val x = l.box; val back = if (deg > 0) Rect(x.top, b.height - x.right, x.bottom, b.height - x.left) else Rect(b.width - x.bottom, x.left, b.width - x.top, x.right); if (out.none { Rect.intersects(it.box, back) && it.text.length >= l.text.length }) { out.removeAll { Rect.intersects(it.box, back) }; out += Line(l.text, back, deg) } }
        }
        return out
    }
    suspend fun barcode(b: Bitmap): String? { ready(); val s = BarcodeScanning.getClient(); return try { s.process(InputImage.fromBitmap(b, 0)).wait().firstNotNullOfOrNull { it.rawValue } } finally { s.close() } }

    /** A photo from the phone, upright and not larger than needed. */
    suspend fun load(context: Context, uri: Uri, max: Int = 2400): Bitmap = withContext(Dispatchers.IO) {
        val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("This photo can't be opened.")
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(data, 0, data.size, size)
        val b = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = (maxOf(size.outWidth, size.outHeight) / max).coerceAtLeast(1) }) ?: throw IOException("This photo can't be opened.")
        val turn = when (ExifInterface(data.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        if (turn == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn) }, true)
    }
    /** For the server's AI: a JPEG that stays under its limit. */
    fun base64(b: Bitmap): String { var q = 86; while (true) { val o = ByteArrayOutputStream(); val s = (1800f / maxOf(b.width, b.height)).coerceAtMost(1f); Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true).compress(Bitmap.CompressFormat.JPEG, q, o); if (o.size() < 5_500_000 || q < 30) return android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP); q -= 15 } }
}

class Shutter {
    internal var take: (((Result<Bitmap>) -> Unit) -> Unit)? = null; var torch: ((Boolean) -> Unit)? = null
    /** Whether the camera is open. Some phones need a few seconds for it. */
    var ready by mutableStateOf(false); internal set
    /** Takes a picture. A camera that was just opened may miss the first one, so it is tried once more. */
    suspend fun photo(): Bitmap = try { shoot() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { kotlinx.coroutines.delay(500); shoot() }
    private suspend fun shoot(): Bitmap = suspendCancellableCoroutine { next -> take?.invoke { r -> r.fold({ next.resume(it) }, { next.resumeWithException(it) }) } ?: next.resumeWithException(IOException("The camera is not ready yet.")) } }

/** The camera picture, or an explanation and another way when it may not be used. */
@Composable
fun CameraView(shutter: Shutter, modifier: Modifier = Modifier, codes: Boolean = false, why: String = "Allow camera access for Perigee in Settings, or choose a photo.", onPhoto: ((Bitmap) -> Unit)? = null, onCode: (String) -> Unit = {}) {
    val context = LocalContext.current; val owner = LocalLifecycleOwner.current
    fun has() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(has()) }; var asked by remember { mutableStateOf(false) }; var broken by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; asked = true }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    DisposableEffect(owner) { val w = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && has()) allowed = true }; owner.lifecycle.addObserver(w); onDispose { owner.lifecycle.removeObserver(w) } }
    if (!allowed || broken) { if (asked || broken) Column(modifier.fillMaxSize().padding(34.dp), androidx.compose.foundation.layout.Arrangement.Center, Alignment.CenterHorizontally) {
        Ic(Lu.CameraOff, null, Color.White.copy(alpha = .8f), 44.dp); Text(if (broken) "The camera can't be used" else "Camera access is off", Modifier.padding(top = 16.dp), style = T.page, color = Color.White); Text(if (broken) "Another app may be using it. You can choose a photo instead." else why, Modifier.padding(vertical = 12.dp), color = Color.White.copy(alpha = .75f), textAlign = TextAlign.Center)
        if (!broken) PrimaryBtn("Open Settings", Modifier.fillMaxWidth()) { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
        if (onPhoto != null) { Gap(10.dp); PhotoPicker(onPhoto) { open -> OutlineBtn("Choose photo", Modifier.fillMaxWidth(), Lu.Image, color = Color.White, onClick = open) } }
    }; return }
    val heard by rememberUpdatedState(onCode)
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(owner, codes) {
        val work = Executors.newSingleThreadExecutor(); val main = ContextCompat.getMainExecutor(context)
        ready(); val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_CODE_128, Barcode.FORMAT_QR_CODE).build())
        var provider: ProcessCameraProvider? = null; var gone = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (gone) return@addListener
            try {
                provider = future.get()
                val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
                val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(2400, 1800), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
                val look = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                look.setAnalyzer(work) { p -> analyse(p, scanner) { main.execute { heard(it) } } }
                provider!!.unbindAll()
                val cam = if (codes) provider!!.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, look) else provider!!.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                cam.cameraInfo.cameraState.observe(owner) { if (!gone) shutter.ready = it.type == androidx.camera.core.CameraState.Type.OPEN && it.error == null }
                shutter.torch = if (cam.cameraInfo.hasFlashUnit()) ({ cam.cameraControl.enableTorch(it) }) else null
                shutter.take = { done -> capture.takePicture(work, object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) { val r = runCatching { image.use { val b = it.toBitmap(); val t = it.imageInfo.rotationDegrees; if (t == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(t.toFloat()) }, true) } }; main.execute { done(r) } }
                    override fun onError(e: ImageCaptureException) { main.execute { done(Result.failure(e)) } }
                }) }
            } catch (_: Exception) { broken = true }
        }, main)
        onDispose { gone = true; shutter.ready = false; shutter.take = null; shutter.torch = null; provider?.unbindAll(); scanner.close(); work.shutdown() }
    }
    AndroidView({ view }, modifier.fillMaxSize())
}

@androidx.annotation.OptIn(ExperimentalGetImage::class)
private fun analyse(p: ImageProxy, scanner: com.google.mlkit.vision.barcode.BarcodeScanner, onCode: (String) -> Unit) {
    val image = p.image ?: return p.close()
    scanner.process(InputImage.fromMediaImage(image, p.imageInfo.rotationDegrees)).addOnSuccessListener { l -> l.firstNotNullOfOrNull { it.rawValue }?.let(onCode) }.addOnCompleteListener { p.close() }
}

@Composable
fun PhotoPicker(onPhoto: (Bitmap) -> Unit, button: @Composable (open: () -> Unit) -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) scope.launch { try { onPhoto(Reads.load(context, uri)) } catch (e: Exception) { Toasts.show(e.message ?: "This photo can't be opened.") } } }
    button { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}
/** Dark around a clear frame with four white corners. */
@Composable
fun Frame(w: Float, ratio: Float, hint: String) = Box(Modifier.fillMaxSize()) {
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val fw = size.width * w; val fh = fw * ratio; val x = (size.width - fw) / 2; val y = (size.height - fh) / 2 - size.height * .04f; val r = 22.dp.toPx(); val l = 34.dp.toPx()
        drawRect(Color.Black.copy(alpha = .5f)); drawRoundRect(Color.Black, Offset(x, y), androidx.compose.ui.geometry.Size(fw, fh), CornerRadius(r), blendMode = BlendMode.Clear)
        val s = Stroke(4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        for ((cx, cy, dx, dy) in listOf(listOf(x, y, 1f, 1f), listOf(x + fw, y, -1f, 1f), listOf(x, y + fh, 1f, -1f), listOf(x + fw, y + fh, -1f, -1f))) drawPath(Path().apply { moveTo(cx, cy + dy * l); lineTo(cx, cy + dy * r); quadraticTo(cx, cy, cx + dx * r, cy); lineTo(cx + dx * l, cy) }, Color.White, style = s)
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) { val h = maxWidth * w * ratio; Text(hint, Modifier.align(Alignment.TopCenter).padding(top = (maxHeight + h) / 2 - maxHeight * .04f + 18.dp), color = Color.White, style = T.rowBold, textAlign = TextAlign.Center) }
}

@Composable
fun ShutterBtn(enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(modifier.size(76.dp).testTag("shutter").border(4.dp, Color.White, Pill).padding(8.dp).clip(Pill).background(Color.White.copy(alpha = if (enabled) 1f else .4f)).clickable(enabled, onClick = onClick).semantics { contentDescription = "Take photo" })

/** Reads one code and closes. Used where only its text matters, such as an ISBN field or an API key shown as a QR code. */
@Composable
fun CodeScanner(onClose: () -> Unit, onText: (String) -> Unit) {
    val shutter = remember { Shutter() }; val scope = rememberCoroutineScope(); var done by remember { mutableStateOf(false) }
    fun got(t: String) { if (!done) { done = true; onText(t); onClose() } }
    androidx.compose.ui.window.Dialog(onClose, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            CameraView(shutter, codes = true, onPhoto = { b -> scope.launch { Reads.barcode(b)?.let(::got) ?: Toasts.show("No barcode was found in this photo") } }, onCode = ::got)
            Frame(.84f, .55f, "Point at the barcode")
            RoundBtn(Lu.X, "Close", 44.dp, Color.Black.copy(alpha = .55f), Color.White, modifier = Modifier.align(Alignment.TopStart).padding(16.dp).padding(top = 28.dp), onClick = onClose)
        }
    }
}
