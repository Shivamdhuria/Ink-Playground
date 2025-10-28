package com.mmartosdev.ink.playground

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Picture
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color.Companion.DarkGray
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.StockTextureBitmapStore
import androidx.ink.brush.color.Color
import androidx.ink.brush.color.toArgb
import androidx.ink.geometry.ImmutableBox
import androidx.ink.geometry.MutableVec
import androidx.ink.geometry.Vec
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.nicos.ink_api_compose.utils.MyLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

private val eraserBox = ImmutableBox.fromCenterAndDimensions(
    Vec.ORIGIN,
    Float.MAX_VALUE,
    Float.MAX_VALUE
)

data class DrawingState(
    val finishedStrokesState: MutableState<Set<Stroke>> = mutableStateOf(emptySet<Stroke>()),
)

@SuppressLint("ClickableViewAccessibility", "RestrictedApi")
@Composable
fun DrawingSurface(
//    innerPadding: PaddingValues,
//    drawingViewModel: DrawingViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    var bitmapRe by remember {
        mutableStateOf(
            createBitmap(1, 1)
        )
    }
    var state by remember { mutableStateOf(DrawingState()) }
    val scope = rememberCoroutineScope()
    var showDialog by remember { mutableStateOf(false) }
    var inProgressStrokesView by remember { mutableStateOf<InProgressStrokesView?>(null) }
    val selectedColor = remember { mutableIntStateOf(Color.Red.toArgb()) }
    var isEraserMode by remember { mutableStateOf(false) }
    var isPaperTextureEnabled by remember { mutableStateOf(false) }
    val canvasStrokeRenderer = CanvasStrokeRenderer.create(
        textureStore = StockTextureBitmapStore(context.resources)
    )
    val currentPointerId = remember { mutableStateOf<Int?>(null) }
    val currentStrokeId = remember { mutableStateOf<InProgressStrokeId?>(null) }
    var defaultBrush by remember {
        mutableStateOf(
            Brush.createWithColorIntArgb(
                family = StockBrushes.markerLatest,
                colorIntArgb = Color.Red.toArgb(),
                size = 10F,
                epsilon = 0.1F
            )
        )
    }

    MyLifecycle(
        onStop = {
//            drawingViewModel.saveDrawing()
        }
    )

    ShowBitmapDialog(
        bitmap = bitmapRe,
        showDialog = showDialog,
        onDismissRequest = { showDialog = false })

    Box(modifier = Modifier.fillMaxSize()) {
        // Background layer - only covers drawing area
        if (isPaperTextureEnabled) {
            PaperTextureBackground()
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(color = androidx.compose.ui.graphics.Color.White)
            ) {}
        }

        // Drawing layer - transparent background so texture shows through
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                val rootView = FrameLayout(context)
                InProgressStrokesView(context).apply {
                    textureBitmapStore = StockTextureBitmapStore(context.resources)

                    eagerInit()
                    addFinishedStrokesListener(
                        object : InProgressStrokesFinishedListener {
                            override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                                state.finishedStrokesState.value += strokes.values
                                inProgressStrokesView?.removeFinishedStrokes(strokes.keys)
                                // Caller must recompose from callback strokes, cannot wait until a later frame.
                                removeFinishedStrokes(strokes.keys)
                            }
                        }
                    )
                    inProgressStrokesView = this
                }
//                val predictor = MotionEventPredictor.newInstance(rootView)
                val touchListener =
                    View.OnTouchListener { view, event ->
//                        predictor.record(event)
//                        val predictedEvent = predictor.predict()

                        try {
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    if (isEraserMode) {
                                        // Erase stroke at touch location
                                        eraseStrokeAtPoint(
                                            x = event.x,
                                            y = event.y,
                                            finishedStrokesState = state.finishedStrokesState
                                        )
                                    } else {
                                        // First pointer - treat it as inking.
                                        view.requestUnbufferedDispatch(event)
                                        val pointerIndex = event.actionIndex
                                        val pointerId = event.getPointerId(pointerIndex)
                                        currentPointerId.value = pointerId
                                        currentStrokeId.value =
                                            inProgressStrokesView?.startStroke(
                                                event = event,
                                                pointerId = pointerId,
                                                brush = defaultBrush
                                            )
                                    }
                                    true
                                }

                                MotionEvent.ACTION_MOVE -> {
                                    if (isEraserMode) {
                                        // Continue erasing strokes along movement path
                                        eraseStrokeAtPoint(
                                            x = event.x,
                                            y = event.y,
                                            finishedStrokesState = state.finishedStrokesState
                                        )
                                    } else {
                                        val pointerId = checkNotNull(currentPointerId.value)
                                        val strokeId = checkNotNull(currentStrokeId.value)

                                        for (pointerIndex in 0 until event.pointerCount) {
                                            if (event.getPointerId(pointerIndex) != pointerId) continue
                                            inProgressStrokesView?.addToStroke(
                                                event,
                                                pointerId,
                                                strokeId,
                                                null
                                            )
                                        }
                                    }
                                    true
                                }

                                MotionEvent.ACTION_UP -> {
                                    if (isEraserMode) {
                                        // Just perform click for eraser mode
                                        view.performClick()
                                    } else {
                                        val pointerIndex = event.actionIndex
                                        val pointerId = event.getPointerId(pointerIndex)
                                        check(pointerId == currentPointerId.value)
                                        val currentStrokeId = checkNotNull(currentStrokeId.value)
                                        inProgressStrokesView?.finishStroke(
                                            event,
                                            pointerId,
                                            currentStrokeId
                                        )
                                        view.performClick()
                                    }
                                    true
                                }

                                MotionEvent.ACTION_CANCEL -> {
                                    if (!isEraserMode) {
                                        val pointerIndex = event.actionIndex
                                        val pointerId = event.getPointerId(pointerIndex)
                                        check(pointerId == currentPointerId.value)

                                        val currentStrokeId = checkNotNull(currentStrokeId.value)
                                        inProgressStrokesView?.cancelStroke(currentStrokeId, event)
                                    }
                                    true
                                }

                                else -> false
                            }
                        } finally {
//                            predictedEvent?.recycle()
                        }

                    }
                rootView.setOnTouchListener(touchListener)
                rootView.addView(inProgressStrokesView)
                rootView
            },
        )

        Canvas(modifier = Modifier) {
            val canvasTransform = Matrix()
            drawContext.canvas.nativeCanvas.concat(canvasTransform)
            val canvas = drawContext.canvas.nativeCanvas

            state.finishedStrokesState.value.forEach { stroke ->
                canvasStrokeRenderer.draw(
                    stroke = stroke,
                    canvas = canvas,
                    strokeToScreenTransform = canvasTransform
                )
            }
        }

        Row(
            modifier = Modifier
                .height(height = 200.dp)
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .safeDrawingPadding(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            PaperTextureToggleButton(
                isPaperTextureEnabled = isPaperTextureEnabled,
                onToggle = { isPaperTextureEnabled = !isPaperTextureEnabled }
            )
            Column {

                EraserToggleButton(
                    isEraserMode = isEraserMode,
                    onToggle = { isEraserMode = !isEraserMode }
                )
                EraseDrawerButton(
                    eraseDrawer = {
                        eraseWholeStrokes(
                            finishedStrokesState = state.finishedStrokesState
                        )
                    }
                )
                CreateBitmapFromStrokeButton(
                    bitmap = {
                        scope.launch {
                            if (state.finishedStrokesState.value.isNotEmpty()) {
                                recordCanvasToBitmap(
                                    strokes = state.finishedStrokesState.value.toList(),
                                    canvasStrokeRenderer = canvasStrokeRenderer,
                                    canvasTransform = Matrix(),
                                    onBitmap = {
                                        bitmapRe = it
                                        showDialog = true
                                    }
                                )
                            }
                        }
                    })
            }
            SelectedColor(
                selectedColor = selectedColor,
                color = Red,
                type = "Marker"
            ) {
                selectedColor.intValue = Red.toArgb()
                defaultBrush = Brush.createWithColorIntArgb(
                    family = StockBrushes.markerLatest,
                    colorIntArgb = Color.Red.toArgb(),
                    size = 10f,
                    epsilon = 0.1f
                )
            }
            SelectedColor(
                type = "Highlighter",
                selectedColor = selectedColor,
                color = Blue
            ) {
                selectedColor.intValue = Blue.toArgb()
                defaultBrush = Brush.createWithColorIntArgb(
                    family = StockBrushes.highlighterLatest,
                    colorIntArgb = Color.Blue.copy(0.3f).toArgb(),
                    size = 50f,
                    epsilon = 0.1f
                )
            }
            SelectedColor(
                type = "Pressure Pen",
                selectedColor = selectedColor,
                color = DarkGray
            ) {
                selectedColor.intValue = DarkGray.toArgb()
                defaultBrush = Brush.createWithColorIntArgb(
                    family = StockBrushes.pressurePenV1,
                    colorIntArgb = Color.DarkGray.copy(1f).toArgb(),
                    size = 10f,
                    epsilon = 0.1f
                )
            }
            SelectedColor(
                type = "TEXTURE Pen (UNSTABLE)",
                selectedColor = selectedColor,
                color = Green
            ) {
                selectedColor.intValue = Green.toArgb()
                defaultBrush = Brush.createWithColorIntArgb(
                    family = StockBrushes.pencilUnstable,
                    colorIntArgb = Color.Black.copy(1f).toArgb(),
                    size = 5f,
                    epsilon = 0.4f
                )
            }
        }
    }
}

@Composable
fun ShowBitmapDialog(bitmap: Bitmap?, showDialog: Boolean, onDismissRequest: () -> Unit) {
    if (bitmap != null && showDialog) {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            title = {
                Text(text = "Bitmap from Stroke")
            },
            text = {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Displayed Bitmap",
                    modifier = Modifier
                )
            },
            confirmButton = {
                Button(onClick = onDismissRequest) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun CreateBitmapFromStrokeButton(bitmap: () -> Unit) {
    Button(
        onClick = {
            bitmap()
        },
    ) {
//        Icon(
//            painter = painterResource(id = R.drawable.baseline_image_24),
//            contentDescription = "image from stroke",
//        )
    }
}

@Composable
fun getTexture(): ImageBitmap {
    val advancedTexture = rememberAdvancedPaperTexture(
        width = 128, height = 128, type = PaperTextureType.FINE_GRAIN, alpha = 0.9f
    )
    return advancedTexture
}

@Composable
private fun PaperTextureBackground() {
    // Generate advanced paper texture using the helper function
    val advancedTexture = getTexture()

    // Create paper texture shader
    val paperShader = ImageShader(
        image = advancedTexture,
        tileModeX = TileMode.Repeated,
        tileModeY = TileMode.Repeated
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = 200.dp) // Exclude UI area at bottom
            .background(color = androidx.compose.ui.graphics.Color(0xFFF8F8F0))
            .background(
                brush = ShaderBrush(paperShader),
                alpha = 0.8f
            )
    )
}

@Composable
private fun PaperTextureToggleButton(isPaperTextureEnabled: Boolean, onToggle: () -> Unit) {
    Button(
        onClick = onToggle,
        colors = if (isPaperTextureEnabled)
            ButtonDefaults.buttonColors(
                containerColor = androidx.compose.ui.graphics.Color.Green.copy(alpha = 0.7f)
            ) else ButtonDefaults.buttonColors()
    ) {
        Text(

            text = if (isPaperTextureEnabled) "Disable Paper Texture" else "Enable Paper Texture",
        )
    }
}

@Composable
private fun EraserToggleButton(isEraserMode: Boolean, onToggle: () -> Unit) {
    Button(
        onClick = onToggle,
        colors = if (isEraserMode)
            ButtonDefaults.buttonColors(
                containerColor = androidx.compose.ui.graphics.Color.Red.copy(alpha = 0.7f)
            ) else ButtonDefaults.buttonColors()
    ) {
//        Icon(
//            painter = painterResource(id = R.drawable.baseline_delete_forever_24),
//            contentDescription = if (isEraserMode) "Exit Eraser" else "Eraser",
//            tint = if (isEraserMode) androidx.compose.ui.graphics.Color.White else LocalContentColor.current
//        )
    }
}

@Composable
private fun EraseDrawerButton(eraseDrawer: () -> Unit) {
    Button(
        onClick = {
            eraseDrawer()
        },
    ) {
//        Icon(
//            painter = painterResource(id = R.drawable.baseline_delete_forever_24),
//            contentDescription = "Delete",
//        )
    }
}

suspend fun recordCanvasToBitmap(
    strokes: List<Stroke>,
    canvasStrokeRenderer: CanvasStrokeRenderer,
    canvasTransform: Matrix? = null, // Optional transform
    onBitmap: (Bitmap) -> Unit,
) = withContext(Dispatchers.Default) {
    val picture = Picture()
    val canvas = picture.beginRecording(
        2000,
        2000
    )

    // Apply the transform before rendering
    canvas.concat(canvasTransform)

    // Render each stroke into the recording canvas
    strokes.forEach { stroke ->
        canvasStrokeRenderer.draw(
            stroke = stroke,
            canvas = canvas,
            strokeToScreenTransform = canvasTransform ?: Matrix()
        )
    }

    picture.endRecording()
    val bitmap = Bitmap.createBitmap(picture)
    onBitmap(bitmap)
}

@SuppressLint("RestrictedApi")
@Composable
private fun SelectedColor(
    type: String = "",
    selectedColor: MutableIntState,
    color: androidx.compose.ui.graphics.Color,
    selectingColor: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {

//        Image(
//            painter = painterResource(id = R.drawable.ic_pencil),
//            contentDescription = "check",
//            colorFilter = ColorFilter.tint(
//                color = color
//            ),
//            modifier = Modifier
//                .size(
//                    height = if (selectedColor.intValue == color.toArgb()) 100.dp else 70.dp,
//                    width = 50.dp
//                )
//                .clickable {
//                    selectedColor.intValue = color.toArgb()
//                    selectingColor()
//                })
        Text("$type")
    }
}

private fun eraseStrokeAtPoint(
    x: Float,
    y: Float,
    finishedStrokesState: MutableState<Set<Stroke>>,
) {
    val eraserSize = 50f // Eraser radius in pixels
    val mutableVec = MutableVec()
    mutableVec.x = x
    mutableVec.y = y
    val eraserBox = ImmutableBox.fromCenterAndDimensions(
        mutableVec,
        eraserSize,
        eraserSize
    )
    val threshold = 0.01f // Lower threshold for more sensitive erasing

    val strokesToErase = finishedStrokesState.value.filter { stroke ->
        stroke.shape.computeCoverageIsGreaterThan(
            box = eraserBox,
            coverageThreshold = threshold,
        )
    }
    if (strokesToErase.isNotEmpty()) {
        Snapshot.withMutableSnapshot {
            finishedStrokesState.value -= strokesToErase
        }
    }
}

private fun eraseWholeStrokes(
    finishedStrokesState: MutableState<Set<Stroke>>,
) {
    val threshold = 0.1f

    val strokesToErase = finishedStrokesState.value.filter { stroke ->
        stroke.shape.computeCoverageIsGreaterThan(
            box = eraserBox,
            coverageThreshold = threshold,
        )
    }
    if (strokesToErase.isNotEmpty()) {
        Snapshot.withMutableSnapshot {
            finishedStrokesState.value -= strokesToErase
        }
    }
}

// Paper texture types
enum class PaperTextureType {
    FINE_GRAIN,
    ROUGH_PAPER,
    CANVAS,
    PARCHMENT
}

@Composable
fun rememberAdvancedPaperTexture(
    width: Int = 128,
    height: Int = 128,
    type: PaperTextureType = PaperTextureType.FINE_GRAIN,
    alpha: Float = 0.1f
): ImageBitmap {
    return remember(width, height, type, alpha) {
        when (type) {
            PaperTextureType.FINE_GRAIN -> createFineGrainTexture(width, height, alpha)
            PaperTextureType.ROUGH_PAPER -> createRoughPaperTexture(width, height, alpha)
            PaperTextureType.CANVAS -> createCanvasTexture(width, height, alpha)
            PaperTextureType.PARCHMENT -> createParchmentTexture(width, height, alpha)
        }
    }
}

fun createFineGrainTexture(width: Int, height: Int, alpha: Float): ImageBitmap {
    val bitmap = ImageBitmap(width, height)
    val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
    val paint = Paint()
    val random = Random(42)

    // Base white background
    paint.color = androidx.compose.ui.graphics.Color.White
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

    // Very fine grain
    paint.color = androidx.compose.ui.graphics.Color.Gray.copy(alpha = alpha * 0.5f)

    repeat(width * height / 8) {
        val x = random.nextFloat() * width
        val y = random.nextFloat() * height

        canvas.drawCircle(
            center = Offset(x, y),
            radius = 0.5f,
            paint = paint
        )
    }

    return bitmap
}

fun createRoughPaperTexture(width: Int, height: Int, alpha: Float): ImageBitmap {
    val bitmap = ImageBitmap(width, height)
    val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
    val paint = Paint()
    val random = Random(123)

    // Base background
    paint.color = androidx.compose.ui.graphics.Color(0xFFF8F8F8)
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

    // Rough texture with clusters
    paint.color = androidx.compose.ui.graphics.Color.Gray.copy(alpha = alpha)

    repeat(width * height / 6) {
        val x = random.nextFloat() * width
        val y = random.nextFloat() * height
        val size = random.nextFloat() * 2f + 0.5f

        canvas.drawCircle(
            center = Offset(x, y),
            radius = size,
            paint = paint
        )
    }

    return bitmap
}

fun createCanvasTexture(width: Int, height: Int, alpha: Float): ImageBitmap {
    val bitmap = ImageBitmap(width, height)
    val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
    val paint = Paint()

    // Base background
    paint.color = androidx.compose.ui.graphics.Color(0xFFFAFAFA)
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

    // Create weave pattern
    paint.color = androidx.compose.ui.graphics.Color.Gray.copy(alpha = alpha)
    paint.strokeWidth = 1f

    // Horizontal lines
    for (y in 0 until height step 8) {
        canvas.drawLine(
            p1 = Offset(0f, y.toFloat()),
            p2 = Offset(width.toFloat(), y.toFloat()),
            paint = paint
        )
    }

    // Vertical lines
    for (x in 0 until width step 8) {
        canvas.drawLine(
            p1 = Offset(x.toFloat(), 0f),
            p2 = Offset(x.toFloat(), height.toFloat()),
            paint = paint
        )
    }

    return bitmap
}

fun createParchmentTexture(width: Int, height: Int, alpha: Float): ImageBitmap {
    val bitmap = ImageBitmap(width, height)
    val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
    val paint = Paint()
    val random = Random(789)

    // Aged paper background
    paint.color = androidx.compose.ui.graphics.Color(0xFFF5F2E8)
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

    // Age spots
    paint.color = androidx.compose.ui.graphics.Color(0xFF8B7355).copy(alpha = alpha * 0.3f)

    repeat(width * height / 20) {
        val x = random.nextFloat() * width
        val y = random.nextFloat() * height
        val size = random.nextFloat() * 3f + 1f

        canvas.drawCircle(
            center = Offset(x, y),
            radius = size,
            paint = paint
        )
    }

    // Fine texture
    paint.color = androidx.compose.ui.graphics.Color(0xFF8B7355).copy(alpha = alpha * 0.8f)

    repeat(width * height / 10) {
        val x = random.nextFloat() * width
        val y = random.nextFloat() * height

        canvas.drawCircle(
            center = Offset(x, y),
            radius = 0.5f,
            paint = paint
        )
    }

    return bitmap
}

val Purple80 = androidx.compose.ui.graphics.Color(0xFFD0BCFF)
val PurpleGrey80 = androidx.compose.ui.graphics.Color(0xFFCCC2DC)
val Pink80 = androidx.compose.ui.graphics.Color(0xFFEFB8C8)

val Purple40 = androidx.compose.ui.graphics.Color(0xFF6650a4)
val PurpleGrey40 = androidx.compose.ui.graphics.Color(0xFF625b71)
val Pink40 = androidx.compose.ui.graphics.Color(0xFF7D5260)

val Red = androidx.compose.ui.graphics.Color.Red
val Green = androidx.compose.ui.graphics.Color.Green
val Blue = androidx.compose.ui.graphics.Color.Blue
val Pink = androidx.compose.ui.graphics.Color(0xFFFFC0CB)