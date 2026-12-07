package com.kienhoang.dualsubreplay.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kienhoang.dualsubreplay.data.SubtitleSegment
import org.json.JSONArray
import org.json.JSONObject

private const val SAVED_LINES_FILE = "dual_sub_saved_lines"
private const val SAVED_LINES_KEY = "lines"
private const val SAVED_LINES_LIMIT = 20_000

/** A subtitle line the user kept, with its translation as it was when saved. */
internal data class SavedLine(
    val videoId: String,
    val startMs: Long,
    val original: String,
    val translation: String,
    val savedAt: Long,
)

/** The subtitle lines the video page is currently using. Lets the page ask the app to save line N. */
internal object LearningSession {
    @Volatile var segments: List<SubtitleSegment> = emptyList()

    @Volatile var videoId: String? = null
}

internal object SavedLinesStore {
    fun preferences(context: Context): SharedPreferences = context.getSharedPreferences(SAVED_LINES_FILE, 0)

    fun load(preferences: SharedPreferences): List<SavedLine> =
        runCatching {
            val array = JSONArray(preferences.getString(SAVED_LINES_KEY, "[]"))
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                SavedLine(
                    videoId = item.optString("v"),
                    startMs = item.optLong("t"),
                    original = item.optString("o"),
                    translation = item.optString("x"),
                    savedAt = item.optLong("s"),
                )
            }
        }.getOrDefault(emptyList())

    private fun write(
        preferences: SharedPreferences,
        lines: List<SavedLine>,
    ) {
        val array = JSONArray()
        lines.forEach {
            array.put(
                JSONObject()
                    .put("v", it.videoId)
                    .put("t", it.startMs)
                    .put("o", it.original)
                    .put("x", it.translation)
                    .put("s", it.savedAt),
            )
        }
        preferences.edit().putString(SAVED_LINES_KEY, array.toString()).apply()
    }

    /** Returns false when the same line of the same video is already saved. */
    fun add(
        context: Context,
        line: SavedLine,
    ): Boolean {
        val preferences = preferences(context)
        val current = load(preferences)
        if (current.any { it.videoId == line.videoId && it.startMs == line.startMs }) return false
        write(preferences, (listOf(line) + current).take(SAVED_LINES_LIMIT))
        return true
    }

    fun remove(
        context: Context,
        line: SavedLine,
    ) {
        val preferences = preferences(context)
        write(preferences, load(preferences).filterNot { it == line })
    }
}

/** Saves line [index] of the current video. Called from the page bridge and from the panel. */
internal fun saveLearningLine(
    context: Context,
    index: Int,
) {
    val segment = LearningSession.segments.getOrNull(index)
    if (segment == null) {
        Toast.makeText(context, "No subtitle line to save", Toast.LENGTH_SHORT).show()
        return
    }
    val line =
        SavedLine(
            videoId = LearningSession.videoId.orEmpty(),
            startMs = segment.startMs,
            original = segment.originalText,
            translation = segment.translatedText.orEmpty(),
            savedAt = System.currentTimeMillis(),
        )
    val added = SavedLinesStore.add(context, line)
    val total = SavedLinesStore.load(SavedLinesStore.preferences(context)).size
    Toast.makeText(context, if (added) "Line saved ($total)" else "Line already saved", Toast.LENGTH_SHORT).show()
}

/** Commands sent by the video page: "auto", "rep" or "save:<line index>". */
internal fun handleLearningCommand(
    context: Context,
    command: String,
) {
    if (command.startsWith("save:")) {
        command.removePrefix("save:").toIntOrNull()?.let { saveLearningLine(context, it) }
    } else {
        toggleLearningSwitch(context, command)
    }
}

@Composable
internal fun rememberSavedLines(): State<List<SavedLine>> {
    val context = LocalContext.current
    val preferences = remember(context) { SavedLinesStore.preferences(context) }
    val state = remember(preferences) { mutableStateOf(SavedLinesStore.load(preferences)) }
    DisposableEffect(preferences) {
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, _ ->
                state.value = SavedLinesStore.load(sharedPreferences)
            }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

/** Panel header button: tap saves the current line, long press opens the list of saved lines. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SaveLineButton(
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 40.dp,
    iconSize: Dp = 22.dp,
) {
    var showList by remember { mutableStateOf(false) }
    Box(
        modifier =
            modifier
                .size(buttonSize)
                .combinedClickable(onClick = onSave, onLongClick = { showList = true }),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.Bookmark,
            contentDescription = "Save this line (long press for saved lines)",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(iconSize),
        )
    }
    if (showList) SavedLinesDialog(onDismiss = { showList = false })
}

private fun formatTime(ms: Long): String {
    val seconds = ms / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

private fun lineText(line: SavedLine): String =
    if (line.translation.isBlank()) line.original else line.original + "\n" + line.translation

@Composable
internal fun SavedLinesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val saved by rememberSavedLines()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF081D20),
            contentColor = Color(0xFFF3FAFA),
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Saved lines (${saved.size})",
                        modifier = Modifier.weight(1f),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                    )
                    IconButton(
                        enabled = saved.isNotEmpty(),
                        onClick = {
                            val all = saved.joinToString("\n\n") { lineText(it) }
                            val send =
                                Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, all)
                            context.startActivity(
                                Intent.createChooser(send, "Share saved lines").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        },
                    ) { Icon(Icons.Default.Share, contentDescription = "Share all saved lines") }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
                }
                if (saved.isEmpty()) {
                    Text(
                        "Nothing saved yet. Use the bookmark icon in the transcript panel, or a gesture set to " +
                            "\"Save this line\".",
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(saved, key = { "${it.videoId}:${it.startMs}:${it.savedAt}" }) { line ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0A2B30)),
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(line.original, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                if (line.translation.isNotBlank()) {
                                    Text(line.translation, color = Color(0xFFB8D8DB), fontSize = 14.sp)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        formatTime(line.startMs),
                                        modifier = Modifier.weight(1f),
                                        color = Color(0xFF8FB3B7),
                                        fontSize = 12.sp,
                                    )
                                    if (line.videoId.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                val link =
                                                    "https://www.youtube.com/watch?v=${line.videoId}" +
                                                        "&t=${line.startMs / 1000}s"
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(link))
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                )
                                            },
                                        ) { Icon(Icons.Default.OpenInNew, contentDescription = "Open on YouTube") }
                                    }
                                    IconButton(
                                        onClick = {
                                            val clipboard =
                                                context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            clipboard.setPrimaryClip(ClipData.newPlainText("line", lineText(line)))
                                            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                        },
                                    ) { Icon(Icons.Default.ContentCopy, contentDescription = "Copy") }
                                    IconButton(onClick = { SavedLinesStore.remove(context, line) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
