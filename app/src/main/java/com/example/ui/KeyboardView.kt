package com.example.ui

import android.graphics.PointF
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.service.SmartKeyboardService
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.hypot

enum class KeyboardTab {
    ALPHA, EMOJI, CLIPBOARD
}

@Composable
fun KeyboardView(service: SmartKeyboardService) {
    val isBangla by service.isBanglaMode.collectAsState()
    val suggestionsList by service.suggestions.collectAsState()
    val activeTab = remember { mutableStateOf(KeyboardTab.ALPHA) }
    
    // Swipe typing path states
    val swipePoints = remember { mutableStateListOf<PointF>() }
    var keyboardWidth = remember { mutableFloatStateOf(0f) }
    var keyboardHeight = remember { mutableFloatStateOf(0f) }

    // Color definitions based on material scheme
    val colorScheme = MaterialTheme.colorScheme
    val keyboardBg = colorScheme.surfaceContainerHigh
    val textPrimary = colorScheme.onSurface
    
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(keyboardBg)
            .padding(bottom = 6.dp)
            .testTag("gboard_container")
    ) {
        // 1. SUGGESTION ROW BAR
        SuggestionBar(
            suggestions = suggestionsList,
            onSuggestionClick = { word ->
                service.selectSuggestion(word)
            },
            activeTab = activeTab.value,
            onChangeTab = { activeTab.value = it },
            isBangla = isBangla,
            service = service
        )

        // Divider
        HorizontalDivider(color = colorScheme.outlineVariant, thickness = 0.5.dp)

        // 2. ACTIVE KEYBOARD PANEL AREA
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
                .onGloballyPositioned { layoutCoordinates ->
                    keyboardWidth.floatValue = layoutCoordinates.size.width.toFloat()
                    keyboardHeight.floatValue = layoutCoordinates.size.height.toFloat()
                }
        ) {
            when (activeTab.value) {
                KeyboardTab.ALPHA -> {
                    // Multi-touch & Swipe Capture Wrapper Area
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(isBangla) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val changes = event.changes
                                        
                                        if (changes.isNotEmpty()) {
                                            val firstChange = changes.first()
                                            
                                            // Handle swipe typing coordinates tracking
                                            if (firstChange.pressed) {
                                                val position = firstChange.position
                                                // Prevent crash on fast offsets
                                                if (position.x in 0f..keyboardWidth.floatValue && 
                                                    position.y in 0f..keyboardHeight.floatValue) {
                                                    swipePoints.add(PointF(position.x, position.y))
                                                }
                                                
                                                // If dragged significantly, consume to ignore bottom individual clicks
                                                if (swipePoints.size > 2) {
                                                    val start = swipePoints.first()
                                                    val distance = hypot(position.x - start.x, position.y - start.y)
                                                    if (distance > 30f) {
                                                        firstChange.consume()
                                                    }
                                                }
                                            } else {
                                                // Touch up: evaluate swipe
                                                if (swipePoints.size > 4) {
                                                    val pointsCopy = swipePoints.toList()
                                                    service.handleSwipeGesture(
                                                        pointsCopy, 
                                                        keyboardWidth.floatValue, 
                                                        keyboardHeight.floatValue
                                                    )
                                                }
                                                swipePoints.clear()
                                            }
                                        }
                                    }
                                }
                            }
                    ) {
                        AlphaKeyboardLayout(
                            isBangla = isBangla,
                            onKeyPress = { char -> service.handleKeyPress(char) },
                            onDelete = { service.handleDelete() },
                            onSpace = { service.handleSpace() },
                            onEnter = { service.handleEnter() },
                            onToggleLanguage = { service.toggleLanguage() }
                        )

                        // 3. GLOWING SWIPE PATH RENDER TRAIL
                        SwipeTrailCanvas(points = swipePoints)
                    }
                }
                
                KeyboardTab.EMOJI -> {
                    EmojiLayout(
                        service = service,
                        onEmojiClick = { emoji ->
                            service.commitTextDirectly(emoji)
                        }
                    )
                }
                
                KeyboardTab.CLIPBOARD -> {
                    ClipboardLayout(
                        service = service,
                        onClipClick = { clip ->
                            service.commitTextDirectly(clip)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun SuggestionBar(
    suggestions: List<String>,
    onSuggestionClick: (String) -> Unit,
    activeTab: KeyboardTab,
    onChangeTab: (KeyboardTab) -> Unit,
    isBangla: Boolean,
    service: SmartKeyboardService
) {
    val colorScheme = MaterialTheme.colorScheme
    
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(colorScheme.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Toolbar quick tab switches
        Row(
            modifier = Modifier
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { onChangeTab(KeyboardTab.ALPHA) },
                modifier = Modifier.size(36.dp)
            ) {
                Text(
                    text = if (isBangla) "বাং" else "abc",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (activeTab == KeyboardTab.ALPHA) colorScheme.primary else colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { onChangeTab(KeyboardTab.EMOJI) },
                modifier = Modifier.size(36.dp)
            ) {
                Text(
                    text = "😊",
                    fontSize = 16.sp,
                    color = if (activeTab == KeyboardTab.EMOJI) colorScheme.primary else colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { onChangeTab(KeyboardTab.CLIPBOARD) },
                modifier = Modifier.size(36.dp)
            ) {
                Text(
                    text = "📋",
                    fontSize = 16.sp,
                    color = if (activeTab == KeyboardTab.CLIPBOARD) colorScheme.primary else colorScheme.onSurfaceVariant
                )
            }
        }

        VerticalDivider(modifier = Modifier.height(24.dp), color = colorScheme.outlineVariant)

        // Suggestion pills list
        if (suggestions.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isBangla) "স্মার্ট এআই কিবোর্ড" else "Gboard Pro Max Offline AI",
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        } else {
            LazyRow(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentPadding = PaddingValues(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(suggestions) { keyword ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(colorScheme.primaryContainer.copy(alpha = 0.4f))
                            .clickable { onSuggestionClick(keyword) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .shadow(0.dp)
                    ) {
                        Text(
                            text = keyword,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = colorScheme.onPrimaryContainer,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SwipeTrailCanvas(points: List<PointF>) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (points.size > 2) {
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                for (i in 1 until points.size) {
                    lineTo(points[i].x, points[i].y)
                }
            }
            // Draw a high contrast, modern Gboard-like trailing path
            drawPath(
                path = path,
                color = Color(0xFF2196F3).copy(alpha = 0.6f),
                style = Stroke(width = 10f, cap = StrokeCap.Round)
            )
            // Beautiful end glow pointer
            drawCircle(
                color = Color(0xFF64B5F6),
                radius = 8f,
                center = Offset(points.last().x, points.last().y)
            )
        }
    }
}

@Composable
fun AlphaKeyboardLayout(
    isBangla: Boolean,
    onKeyPress: (Char) -> Unit,
    onDelete: () -> Unit,
    onSpace: () -> Unit,
    onEnter: () -> Unit,
    onToggleLanguage: () -> Unit
) {
    val englishRows = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf("Shift", "z", "x", "c", "v", "b", "n", "m", "⌫")
    )

    // Phonetic/Easy Bangla key positions mapping standard alphabets & modifiers list
    val banglaRows = listOf(
        listOf("অ", "আ", "ই", "উ", "এ", "ও", "ক", "খ", "গ", "ঘ"),
        listOf("চ", "ছ", "জ", "ঝ", "ট", "ঠ", "ড", "ঢ", "ত", "থ"),
        listOf("দ", "ধ", "ন", "প", "ফ", "ব", "ভ", "ম", "য", "র"),
        listOf("লা", "লি", "লে", "লো", "স", "হ", "ড়", "য়", "ং", "⌫")
    )

    val rows = if (isBangla) banglaRows else englishRows

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        rows.forEach { rowList ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                rowList.forEach { keyLabel ->
                    val isSpecial = keyLabel == "Shift" || keyLabel == "⌫"
                    val weight = if (keyLabel == "Shift" || keyLabel == "⌫") 1.4f else 1.0f
                    
                    KeyboardKeyBox(
                        label = keyLabel,
                        isSpecial = isSpecial,
                        modifier = Modifier.weight(weight),
                        onClick = {
                            when (keyLabel) {
                                "⌫" -> onDelete()
                                "Shift" -> { /* No op for simple layout capitalization cases */ }
                                else -> {
                                    onKeyPress(keyLabel.first())
                                }
                            }
                        }
                    )
                }
            }
        }

        // Bottom Controls Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Language Button Toggle
            KeyboardKeyBox(
                label = if (isBangla) "EN" else "বাং",
                isSpecial = true,
                modifier = Modifier.weight(1.5f),
                onClick = onToggleLanguage
            )

            // Space key
            KeyboardKeyBox(
                label = "SPACE",
                isSpecial = false,
                modifier = Modifier.weight(4.5f),
                onClick = onSpace
            )

            // Submit / Enter Button
            KeyboardKeyBox(
                label = "ENTER",
                isSpecial = true,
                modifier = Modifier.weight(1.5f),
                onClick = onEnter
            )
        }
    }
}

@Composable
fun KeyboardKeyBox(
    label: String,
    isSpecial: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val buttonBg = if (isSpecial) colorScheme.surfaceVariant else colorScheme.surface
    val contentColor = if (isSpecial) colorScheme.primary else colorScheme.onSurface

    Box(
        modifier = modifier
            .fillMaxHeight()
            .shadow(1.dp, shape = RoundedCornerShape(6.dp))
            .background(buttonBg, shape = RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        // Scale labels
        val textFontSize = if (label == "SPACE" || label == "ENTER") 12.sp else 16.sp
        Text(
            text = label,
            fontSize = textFontSize,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun EmojiLayout(service: SmartKeyboardService, onEmojiClick: (String) -> Unit) {
    val recentEmojis by service.recentEmojis.collectAsState()
    val colorScheme = MaterialTheme.colorScheme

    val emojiCategories = remember {
        listOf(
            listOf("😊", "😂", "😃", "😄", "😅", "😆", "😉", "😍", "😘", "😗", "😙", "😚", "☺", "😋", "😛", "😜", "😝", "😞", "😟", "😠"),
            listOf("🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼", "🐨", "🐯", "🦁", "🐮", "🐷", "🐸", "🐵", "🐔", "🐧", "🐦", "🦆", "🦅"),
            listOf("🍏", "🍎", "🍐", "🍊", "🍋", "🍌", "🍉", "🍇", "🍓", "🍈", "🍒", "🍑", "🍍", "🥥", "🥝", "🍅", "🍆", "🥑", "🥦", "🌽"),
            listOf("⚽", "🏀", "🏈", "⚾", "🎾", "🏐", "🏉", "🎱", "🏓", "🏸", "🥅", "⛳", "⛸", "🎣", "🎽", "🎿", "🎯", "🎮", "🕹", "🎰")
        )
    }

    val flatEmojis = remember { emojiCategories.flatten() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(6.dp)
    ) {
        // Recent emojis horizontal scroll
        Text(
            text = "Recents",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
        )
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(recentEmojis) { emoji ->
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(colorScheme.surface, shape = RoundedCornerShape(18.dp))
                        .clip(RoundedCornerShape(18.dp))
                        .clickable {
                            onEmojiClick(emoji)
                            service.recordUsedEmoji(emoji)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(emoji, fontSize = 18.sp)
                }
            }
        }

        HorizontalDivider(color = colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))

        // All emoji categories sorted in grids
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 40.dp),
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            items(flatEmojis) { emoji ->
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            onEmojiClick(emoji)
                            service.recordUsedEmoji(emoji)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(emoji, fontSize = 20.sp)
                }
            }
        }
    }
}

@Composable
fun ClipboardLayout(service: SmartKeyboardService, onClipClick: (String) -> Unit) {
    val clipboardHistory by service.clipboardHistory.collectAsState()
    val colorScheme = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Clipboard History",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.primary,
                modifier = Modifier.padding(start = 4.dp)
            )
            Text(
                text = "Tap to paste",
                fontSize = 11.sp,
                color = colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            )
        }

        HorizontalDivider(color = colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))

        if (clipboardHistory.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No history items found.\nWords you copy will appear here.",
                    textAlign = TextAlign.Center,
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 4.dp)
            ) {
                items(clipboardHistory) { clipText ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(55.dp)
                            .shadow(1.dp, shape = RoundedCornerShape(8.dp))
                            .background(colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onClipClick(clipText) }
                            .padding(8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = clipText,
                            fontSize = 12.sp,
                            maxLines = 2,
                            color = colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
