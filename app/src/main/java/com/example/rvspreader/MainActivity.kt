package com.example.rvspreader

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.rvspreader.ui.theme.RvspReaderTheme
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.InputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        enableEdgeToEdge()
        setContent {
            RvspReaderTheme {
                MainNavigation()
            }
        }
    }
}

data class RecentPdf(val name: String, val uriString: String, val index: Int)

class ReaderViewModel(context: Context) : ViewModel() {
    var words by mutableStateOf<List<String>>(emptyList())
    var currentWordIndex by mutableIntStateOf(0)
    var isReading by mutableStateOf(false)
    var fileName by mutableStateOf("")
    var currentUri by mutableStateOf<Uri?>(null)
    
    var wpm by mutableIntStateOf(300)
    var library = mutableStateListOf<RecentPdf>()

    private val prefs = context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)

    init {
        loadLibrary()
        wpm = prefs.getInt("wpm", 300)
    }

    private fun loadLibrary() {
        val savedUris = prefs.getStringSet("pdf_uris", emptySet()) ?: emptySet()
        library.clear()
        savedUris.forEach { uriStr ->
            val name = prefs.getString("name_$uriStr", "Unknown") ?: "Unknown"
            val index = prefs.getInt("index_$uriStr", 0)
            library.add(RecentPdf(name, uriStr, index))
        }
    }

    private fun saveLibrary() {
        prefs.edit().putStringSet("pdf_uris", library.map { it.uriString }.toSet()).apply()
        library.forEach { pdf ->
            prefs.edit().putString("name_${pdf.uriString}", pdf.name).apply()
            prefs.edit().putInt("index_${pdf.uriString}", pdf.index).apply()
        }
    }

    fun saveCurrentProgress() {
        currentUri?.let { uri ->
            val uriStr = uri.toString()
            val name = fileName
            val index = currentWordIndex
            
            val existing = library.find { it.uriString == uriStr }
            if (existing != null) {
                val updated = existing.copy(index = index)
                val listIndex = library.indexOf(existing)
                library[listIndex] = updated
            } else {
                library.add(RecentPdf(name, uriStr, index))
            }
            saveLibrary()
        }
    }

    fun removePdf(pdf: RecentPdf) {
        library.remove(pdf)
        prefs.edit().remove("name_${pdf.uriString}").apply()
        prefs.edit().remove("index_${pdf.uriString}").apply()
        saveLibrary()
    }

    fun loadPdf(context: Context, uri: Uri, startAt: Int = 0) {
        currentUri = uri
        val name = getFileName(context, uri) ?: "Unknown PDF"
        fileName = name
        
        viewModelScope.launch {
            try {
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    val text = extractTextFromPdf(inputStream)
                    words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
                    currentWordIndex = startAt.coerceIn(0, words.size.coerceAtLeast(1) - 1)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun getFileName(context: Context, uri: Uri): String? {
        var name: String? = null
        if (uri.scheme == "content") {
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val columnIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (columnIndex != -1) name = it.getString(columnIndex)
                }
            }
        }
        return name ?: uri.lastPathSegment
    }

    private fun extractTextFromPdf(inputStream: InputStream): String {
        val document = PDDocument.load(inputStream)
        val stripper = PDFTextStripper()
        val text = stripper.getText(document)
        document.close()
        return text
    }

    fun nextWord() {
        if (currentWordIndex < words.size - 1) {
            currentWordIndex++
        } else {
            isReading = false
        }
    }

    fun updateWpm(delta: Int) {
        wpm = (wpm + delta).coerceIn(50, 1000)
        prefs.edit().putInt("wpm", wpm).apply()
    }
}

@Composable
fun MainNavigation() {
    val context = LocalContext.current
    val navController = rememberNavController()
    val viewModel: ReaderViewModel = viewModel { ReaderViewModel(context) }

    NavHost(navController = navController, startDestination = "library") {
        composable("library") {
            LibraryScreen(navController, viewModel)
        }
        composable("reader") {
            ReaderScreen(navController, viewModel)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(navController: NavController, viewModel: ReaderViewModel) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.loadPdf(context, it)
            navController.navigate("reader")
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("PDF Library") }) },
        floatingActionButton = {
            FloatingActionButton(onClick = { launcher.launch("application/pdf") }) {
                Text("+", fontSize = 24.sp)
            }
        }
    ) { padding ->
        if (viewModel.library.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("No PDFs in library. Tap + to add.")
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(viewModel.library) { pdf ->
                    ListItem(
                        headlineContent = { Text(pdf.name) },
                        supportingContent = { 
                            val progress = if (pdf.index > 0) "Last at word ${pdf.index}" else "New"
                            Text(progress)
                        },
                        trailingContent = {
                            IconButton(onClick = { viewModel.removePdf(pdf) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove")
                            }
                        },
                        modifier = Modifier.pointerInput(pdf) {
                            detectTapGestures(onTap = {
                                viewModel.loadPdf(context, Uri.parse(pdf.uriString), pdf.index)
                                navController.navigate("reader")
                            })
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(navController: NavController, viewModel: ReaderViewModel) {
    val progress = if (viewModel.words.isEmpty()) 0 else (viewModel.currentWordIndex * 100 / viewModel.words.size)

    // Auto-advance logic
    LaunchedEffect(viewModel.isReading, viewModel.wpm) {
        if (viewModel.isReading) {
            val delayMillis = (60000L / viewModel.wpm)
            while (viewModel.isReading) {
                viewModel.nextWord()
                delay(delayMillis)
            }
        }
    }
    
    // Save progress when leaving
    DisposableEffect(Unit) {
        onDispose {
            viewModel.saveCurrentProgress()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(viewModel.fileName) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Text("$progress%", modifier = Modifier.padding(end = 16.dp), style = MaterialTheme.typography.bodyLarge)
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Main Interaction Area
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val startTime = System.currentTimeMillis()
                            var dragStarted = false
                            
                            while (true) {
                                val event = awaitPointerEvent()
                                val anyPressed = event.changes.any { it.pressed }
                                if (!anyPressed) break
                                
                                val change = event.changes.first()
                                val totalDrag = abs(change.position.x - down.position.x)
                                val elapsed = System.currentTimeMillis() - startTime
                                
                                if (totalDrag > 15f) { // Movement detected
                                    if (!dragStarted) {
                                        dragStarted = true
                                    }
                                } else if (elapsed > 100 && !dragStarted) {
                                    // Not moving much and held for 100ms -> Start reading
                                    viewModel.isReading = true
                                }
                                
                                // Consume move events to prevent parent from scrolling if any
                                if (dragStarted) change.consume()
                            }
                            
                            val finalDuration = System.currentTimeMillis() - startTime
                            viewModel.isReading = false
                            
                            // Handle Tap for stepping if not dragging and very short duration
                            if (finalDuration < 200 && !dragStarted) {
                                val width = size.width
                                when {
                                    down.position.x < width / 3 -> {
                                        viewModel.currentWordIndex = (viewModel.currentWordIndex - 1).coerceAtLeast(0)
                                    }
                                    down.position.x > width * 2 / 3 -> {
                                        viewModel.currentWordIndex = (viewModel.currentWordIndex + 1).coerceAtMost(viewModel.words.size - 1)
                                    }
                                }
                            }
                        }
                    }
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (viewModel.isReading) {
                        if (viewModel.words.isNotEmpty() && viewModel.currentWordIndex < viewModel.words.size) {
                            AnchoredRsvpWord(viewModel.words[viewModel.currentWordIndex])
                        } else if (viewModel.words.isEmpty()) {
                            Text("Loading...")
                        } else {
                            Text("End of document")
                        }
                    } else {
                        if (viewModel.words.isNotEmpty()) {
                            NavigationParagraph(viewModel)
                        } else {
                            Text("Loading...")
                        }
                    }
                }
            }

            // WPM Controls - Moved to Top Left (under top bar) to be out of the way
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { viewModel.updateWpm(10) },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Faster")
                    }
                    
                    Text(
                        "${viewModel.wpm}", 
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    IconButton(
                        onClick = { viewModel.updateWpm(-10) },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "Slower")
                    }
                }
            }
            
            // Info Overlay (bottom)
            Text(
                "Hold to read | Tap sides to step | Tap words to jump",
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp),
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray.copy(alpha = 0.7f)
            )
        }
    }
}

@Composable
fun AnchoredRsvpWord(word: String) {
    val orpIndex = calculateOrpIndex(word)
    val prefix = word.substring(0, orpIndex)
    val orpChar = word[orpIndex].toString()
    val suffix = word.substring(orpIndex + 1)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        // Left side (Prefix) - Aligned to end of this box
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(
                text = prefix,
                fontSize = 48.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        
        // Center (ORP) - Anchored at the midpoint
        Text(
            text = orpChar,
            fontSize = 48.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = Color.Red
        )

        // Right side (Suffix) - Aligned to start of this box
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            Text(
                text = suffix,
                fontSize = 48.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NavigationParagraph(viewModel: ReaderViewModel) {
    val windowSize = 15
    val words = viewModel.words
    val currentIndex = viewModel.currentWordIndex
    
    val start = (currentIndex - windowSize).coerceAtLeast(0)
    val end = (currentIndex + windowSize).coerceAtMost(words.size - 1)
    val displayWords = words.subList(start, end + 1)

    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        horizontalArrangement = Arrangement.Center
    ) {
        displayWords.forEachIndexed { i, word ->
            val globalIndex = start + i
            val isCurrent = globalIndex == currentIndex
            
            Text(
                text = word,
                modifier = Modifier
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .pointerInput(globalIndex) {
                        detectTapGestures {
                            viewModel.currentWordIndex = globalIndex
                        }
                    },
                fontSize = if (isCurrent) 22.sp else 18.sp,
                color = if (isCurrent) Color.Red else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                fontFamily = FontFamily.Serif
            )
        }
    }
}

fun calculateOrpIndex(word: String): Int {
    val length = word.length
    return when {
        length <= 1 -> 0
        length <= 5 -> 1
        length <= 9 -> 2
        length <= 13 -> 3
        else -> 4
    }.coerceAtMost(length - 1)
}
