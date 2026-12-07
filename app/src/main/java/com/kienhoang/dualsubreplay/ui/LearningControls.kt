package com.kienhoang.dualsubreplay.ui

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kienhoang.dualsubreplay.data.SubtitleSegment
import kotlin.math.abs

internal const val AUTO_PAUSE_PREFERENCE = "learning_auto_pause"
internal const val TAP_PLAY_PAUSE_PREFERENCE = "learning_tap_play_pause"
internal const val SWIPE_LINES_PREFERENCE = "learning_swipe_lines"
internal const val HIDE_CONTROLS_PREFERENCE = "learning_hide_controls"
internal const val AUTO_REPEAT_PREFERENCE = "learning_auto_repeat"
private const val LEARNING_PREFERENCES_NAME = "dual_sub_preferences"

/** Auto pause waits this long after the last spoken word so the word is not cut off. */
private const val AUTO_PAUSE_TAIL_MS = 200L

/** Minimum drag distance (in pixels) before a swipe on the transcript panel counts. */
private const val PANEL_SWIPE_DISTANCE = 80f

/** What a gesture can do. The id is stored in preferences and understood by the page script. */
internal val GESTURE_ACTIONS: List<Pair<String, String>> =
    listOf(
        "none" to "Nothing",
        "toggle" to "Play / pause",
        "prev" to "Previous line",
        "next" to "Next line",
        "repeat" to "Repeat this line",
        "shot" to "Screenshot",
        "save" to "Save this line",
        "auto" to "Turn auto pause on / off",
        "rep" to "Turn auto repeat on / off",
        "back5" to "Back 5 seconds",
        "fwd5" to "Forward 5 seconds",
        "slower" to "Slower speed",
        "faster" to "Faster speed",
    )

internal val GESTURE_CONTEXTS: List<Pair<String, String>> =
    listOf(
        "inline" to "Video (not full screen)",
        "full" to "Full screen video",
        "panel" to "Transcript panel",
    )

/** The finger movement: "left" is a swipe from right to left, "right" from left to right. */
internal val GESTURE_KINDS: List<Pair<String, String>> =
    listOf(
        "tap" to "Tap",
        "left" to "Swipe right to left",
        "right" to "Swipe left to right",
        "up" to "Swipe up",
        "down" to "Swipe down",
    )

internal val DEFAULT_GESTURES: Map<String, String> =
    mapOf("tap" to "toggle", "left" to "next", "right" to "prev", "up" to "shot", "down" to "repeat")

internal fun gesturePrefKey(context: String, kind: String): String = "gesture_${context}_$kind"

private fun gestureAction(preferences: SharedPreferences, context: String, kind: String): String {
    val fallback = DEFAULT_GESTURES.getValue(kind)
    val stored = preferences.getString(gesturePrefKey(context, kind), fallback) ?: fallback
    return if (GESTURE_ACTIONS.any { it.first == stored }) stored else fallback
}

private fun gestureMap(preferences: SharedPreferences, context: String): Map<String, String> =
    GESTURE_KINDS.associate { (kind, _) -> kind to gestureAction(preferences, context, kind) }

private fun gestureJson(preferences: SharedPreferences): String {
    val builder = StringBuilder("{")
    listOf("inline", "full").forEachIndexed { index, context ->
        if (index > 0) builder.append(',')
        builder.append('"').append(context).append("\":{")
        gestureMap(preferences, context).entries.forEachIndexed { i, entry ->
            if (i > 0) builder.append(',')
            builder.append('"').append(entry.key).append("\":\"").append(entry.value).append('"')
        }
        builder.append('}')
    }
    return builder.append('}').toString()
}

@Composable
private fun rememberLearningFlag(
    key: String,
    default: Boolean = true,
): State<Boolean> {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0) }
    val flag = remember(preferences, key) { mutableStateOf(preferences.getBoolean(key, default)) }
    DisposableEffect(preferences, key) {
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, changedKey ->
                if (changedKey == key) flag.value = sharedPreferences.getBoolean(key, default)
            }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return flag
}

/** Follows any gesture preference and re-reads it with [read]. */
@Composable
private fun <T> rememberGestureState(read: (SharedPreferences) -> T): State<T> {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0) }
    val state = remember(preferences) { mutableStateOf(read(preferences)) }
    DisposableEffect(preferences) {
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, changedKey ->
                if (changedKey == null || changedKey.startsWith("gesture_")) state.value = read(sharedPreferences)
            }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

/** The action chosen for each gesture on the transcript panel. */
@Composable
internal fun rememberPanelGestureActions(): State<Map<String, String>> =
    rememberGestureState { gestureMap(it, "panel") }

/** Runs a gesture action. Switches are flipped here; everything else goes to the video page. */
internal fun runLearningAction(
    context: Context,
    action: String,
    sendToPage: (String) -> Unit,
) {
    when (action) {
        "none", "" -> Unit
        "auto", "rep" -> toggleLearningSwitch(context, action)
        else -> sendToPage(action)
    }
}

/** Flips auto pause ("auto") or auto repeat ("rep"). Also called by the video page through a bridge. */
internal fun toggleLearningSwitch(
    context: Context,
    command: String,
) {
    val preferences = context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0)
    val (key, default, label) =
        when (command) {
            "auto" -> Triple(AUTO_PAUSE_PREFERENCE, true, "Auto pause")
            "rep" -> Triple(AUTO_REPEAT_PREFERENCE, false, "Auto repeat")
            else -> return
        }
    val next = !preferences.getBoolean(key, default)
    preferences.edit().putBoolean(key, next).apply()
    Toast.makeText(context, label + if (next) " on" else " off", Toast.LENGTH_SHORT).show()
}

/**
 * Sends the subtitle line times and the switches (auto pause, auto repeat, tap, swipe, hide player
 * buttons) and the chosen gesture actions to the YouTube page. The page script does the work.
 */
@Composable
internal fun BindLearningControls(
    segments: List<SubtitleSegment>,
    videoId: String?,
    controller: YouTubeWebController,
) {
    val autoPause by rememberLearningFlag(AUTO_PAUSE_PREFERENCE)
    val autoRepeat by rememberLearningFlag(AUTO_REPEAT_PREFERENCE, false)
    val tapPlayPause by rememberLearningFlag(TAP_PLAY_PAUSE_PREFERENCE)
    val swipeLines by rememberLearningFlag(SWIPE_LINES_PREFERENCE)
    val hideControls by rememberLearningFlag(HIDE_CONTROLS_PREFERENCE)
    val gestures by rememberGestureState { gestureJson(it) }
    SideEffect {
        LearningSession.segments = segments
        LearningSession.videoId = videoId
    }
    LaunchedEffect(
        videoId,
        segments.size,
        segments.firstOrNull()?.startMs,
        segments.lastOrNull()?.endMs,
        autoPause,
        autoRepeat,
        tapPlayPause,
        swipeLines,
        hideControls,
        gestures,
    ) {
        controller.configureLearning(
            webLearningControlsScript(
                segments,
                autoPause,
                tapPlayPause,
                swipeLines,
                hideControls,
                autoRepeat,
                gestures,
            ),
        )
    }
}

@Composable
internal fun LearningControlsSettings() {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0) }
    val autoPause by rememberLearningFlag(AUTO_PAUSE_PREFERENCE)
    val autoRepeat by rememberLearningFlag(AUTO_REPEAT_PREFERENCE, false)
    val tapPlayPause by rememberLearningFlag(TAP_PLAY_PAUSE_PREFERENCE)
    val swipeLines by rememberLearningFlag(SWIPE_LINES_PREFERENCE)
    val hideControls by rememberLearningFlag(HIDE_CONTROLS_PREFERENCE)
    SettingsSubheading("Learning controls")
    SettingsSwitchRow(
        title = "Auto pause",
        description = "Pause at the end of each line. Play repeats it; swipe to move on.",
        checked = autoPause,
        onCheckedChange = { preferences.edit().putBoolean(AUTO_PAUSE_PREFERENCE, it).apply() },
        testTag = "learning_auto_pause_switch",
    )
    SettingsSwitchRow(
        title = "Auto repeat",
        description = "Keep replaying the current line until you move to another line.",
        checked = autoRepeat,
        onCheckedChange = { preferences.edit().putBoolean(AUTO_REPEAT_PREFERENCE, it).apply() },
        testTag = "learning_auto_repeat_switch",
    )
    SettingsSwitchRow(
        title = "Tap video to play or pause",
        description = "Turns the tap gesture on the video on or off.",
        checked = tapPlayPause,
        onCheckedChange = { preferences.edit().putBoolean(TAP_PLAY_PAUSE_PREFERENCE, it).apply() },
        testTag = "learning_tap_play_pause_switch",
    )
    SettingsSwitchRow(
        title = "Swipe gestures on the video",
        description = "Turns the four swipe gestures on the video on or off.",
        checked = swipeLines,
        onCheckedChange = { preferences.edit().putBoolean(SWIPE_LINES_PREFERENCE, it).apply() },
        testTag = "learning_swipe_lines_switch",
    )
    SettingsSwitchRow(
        title = "Hide player buttons",
        description =
            "Hides YouTube's previous, play and next buttons so subtitles stay readable. " +
                "Needs tap to play or pause.",
        checked = hideControls,
        onCheckedChange = { preferences.edit().putBoolean(HIDE_CONTROLS_PREFERENCE, it).apply() },
        testTag = "learning_hide_controls_switch",
    )
    SettingsSubheading("Gestures")
    Text("Choose what each gesture does on the video and on the transcript panel.")
    GESTURE_CONTEXTS.forEach { (gestureContext, contextLabel) ->
        Text(contextLabel, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
        GESTURE_KINDS.forEach { (kind, kindLabel) ->
            GestureActionPicker(kindLabel, gesturePrefKey(gestureContext, kind), DEFAULT_GESTURES.getValue(kind))
        }
    }
    var showSavedLines by remember { mutableStateOf(false) }
    val savedLines by rememberSavedLines()
    TextButton(onClick = { showSavedLines = true }) { Text("Saved lines (${savedLines.size})") }
    if (showSavedLines) SavedLinesDialog(onDismiss = { showSavedLines = false })
    TextButton(
        onClick = {
            val editor = preferences.edit()
            GESTURE_CONTEXTS.forEach { (gestureContext, _) ->
                GESTURE_KINDS.forEach { (kind, _) -> editor.remove(gesturePrefKey(gestureContext, kind)) }
            }
            editor.apply()
        },
    ) {
        Text("Reset gestures to default")
    }
}

@Composable
private fun GestureActionPicker(
    label: String,
    preferenceKey: String,
    default: String,
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0) }
    val current by rememberGestureState { it.getString(preferenceKey, default) ?: default }
    var open by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Box {
            Text(
                GESTURE_ACTIONS.firstOrNull { it.first == current }?.second ?: "Nothing",
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                GESTURE_ACTIONS.forEach { (id, name) ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                            preferences.edit().putString(preferenceKey, id).apply()
                            open = false
                        },
                    )
                }
            }
        }
    }
}

/**
 * A small on/off button for the transcript panel's header: toggles auto pause after each line.
 * It writes the same preference as the settings switch, so both stay in sync.
 */
@Composable
internal fun AutoPauseToggleButton(
    modifier: Modifier = Modifier,
    buttonSize: Dp = 40.dp,
    iconSize: Dp = 22.dp,
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0) }
    val autoPause by rememberLearningFlag(AUTO_PAUSE_PREFERENCE)
    IconToggleButton(
        checked = autoPause,
        onCheckedChange = { preferences.edit().putBoolean(AUTO_PAUSE_PREFERENCE, it).apply() },
        modifier = modifier.size(buttonSize),
    ) {
        Icon(
            Icons.Default.Pause,
            contentDescription = if (autoPause) "Auto pause is on" else "Auto pause is off",
            tint = if (autoPause) MaterialTheme.colorScheme.primary else Color(0xFF6E8588),
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Panel header button: keeps repeating the current line until you move to another one. */
@Composable
internal fun AutoRepeatToggleButton(
    modifier: Modifier = Modifier,
    buttonSize: Dp = 40.dp,
    iconSize: Dp = 22.dp,
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0) }
    val autoRepeat by rememberLearningFlag(AUTO_REPEAT_PREFERENCE, false)
    IconToggleButton(
        checked = autoRepeat,
        onCheckedChange = { preferences.edit().putBoolean(AUTO_REPEAT_PREFERENCE, it).apply() },
        modifier = modifier.size(buttonSize),
    ) {
        Icon(
            Icons.Default.RepeatOne,
            contentDescription = if (autoRepeat) "Auto repeat is on" else "Auto repeat is off",
            tint = if (autoRepeat) MaterialTheme.colorScheme.primary else Color(0xFF6E8588),
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Tap and four-direction swipe detection for native panels (for example the transcript panel).
 * Vertical swipes compete with list scrolling, so attach this to a header or a non-scrolling area.
 */
internal fun Modifier.learningGestures(
    onTap: () -> Unit = {},
    onSwipeLeft: () -> Unit = {},
    onSwipeRight: () -> Unit = {},
    onSwipeUp: () -> Unit = {},
    onSwipeDown: () -> Unit = {},
): Modifier =
    composed {
        val tap by rememberUpdatedState(onTap)
        val left by rememberUpdatedState(onSwipeLeft)
        val right by rememberUpdatedState(onSwipeRight)
        val up by rememberUpdatedState(onSwipeUp)
        val down by rememberUpdatedState(onSwipeDown)
        this
            .pointerInput(Unit) { detectTapGestures(onTap = { tap() }) }
            .pointerInput(Unit) {
                var total = Offset.Zero
                detectDragGestures(
                    onDragStart = { total = Offset.Zero },
                    onDragEnd = {
                        val horizontal = abs(total.x) > 1.5f * abs(total.y)
                        val vertical = abs(total.y) > 1.5f * abs(total.x)
                        when {
                            horizontal && total.x >= PANEL_SWIPE_DISTANCE -> right()
                            horizontal && total.x <= -PANEL_SWIPE_DISTANCE -> left()
                            vertical && total.y >= PANEL_SWIPE_DISTANCE -> down()
                            vertical && total.y <= -PANEL_SWIPE_DISTANCE -> up()
                        }
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        total += amount
                    },
                )
            }
    }

/**
 * Script that sends one command to the video page: toggle, next, prev, repeat, shot or auto.
 * Run it with the same web controller call that runs other page scripts.
 */
internal fun learningCommandScript(command: String): String {
    val safe = command.filter { it.isLetter() }
    return "(function(){var s=window.__dualSubLearning;if(s&&s.cmd){s.cmd('$safe');}})();"
}

/** The moment auto pause stops a line: just after its last spoken word, never after its display end. */
internal fun learningPauseMs(segment: SubtitleSegment): Long {
    val lastWordEnd = segment.words.lastOrNull()?.endMs ?: return segment.endMs
    val latest = segment.endMs.coerceAtLeast(segment.startMs + 1)
    return (lastWordEnd + AUTO_PAUSE_TAIL_MS).coerceIn(segment.startMs + 1, latest)
}

internal fun webLearningControlsScript(
    segments: List<SubtitleSegment>,
    autoPause: Boolean,
    tapPlayPause: Boolean,
    swipeLines: Boolean,
    hideControls: Boolean,
    autoRepeat: Boolean,
    gesturesJson: String,
): String {
    val lines = StringBuilder("[")
    segments.forEachIndexed { index, segment ->
        if (index > 0) lines.append(',')
        val startSeconds = segment.startMs / 1000.0
        val pauseSeconds = learningPauseMs(segment) / 1000.0
        lines.append("[$startSeconds,$pauseSeconds]")
    }
    lines.append(']')
    val values =
        mapOf(
            "__SEGMENTS__" to lines.toString(),
            "__AUTO__" to autoPause.toString(),
            "__TAP__" to tapPlayPause.toString(),
            "__SWIPE__" to swipeLines.toString(),
            "__HIDE__" to hideControls.toString(),
            "__REP__" to autoRepeat.toString(),
            "__ACTIONS__" to gesturesJson,
        )
    var script = LEARNING_CONTROLS_SCRIPT
    for ((placeholder, value) in values) {
        script = script.replace(placeholder, value)
    }
    return script
}

/**
 * Runs inside the YouTube page. Installed once per page; later calls only replace the line times and
 * switches. Auto pause pauses at the end of the current line and rewinds to its start, so Play
 * repeats it. Swipe sideways: previous or next line. Swipe down: repeat the line. Swipe up: screenshot.
 *
 * Screenshots are handed to the app through window.DualSubShot.postMessage(fileName + '|' + dataUrl).
 * Without that bridge the script falls back to a normal browser download.
 */
private val LEARNING_CONTROLS_SCRIPT: String =
    """
(function() {
  var host = String(location.hostname || '').toLowerCase();
  if (location.protocol !== 'https:' ||
      !(host === 'youtube.com' || host.slice(-12) === '.youtube.com')) return false;
  var S = window.__dualSubLearning;
  if (!S) {
    S = window.__dualSubLearning = { segs: [], cur: -1, lastT: -1, auto: false, tap: false, swipe: false, hide: false, rep: false, act: {} };
    installLearning(S);
  }
  S.segs = __SEGMENTS__;
  S.auto = __AUTO__;
  S.tap = __TAP__;
  S.swipe = __SWIPE__;
  S.hide = __HIDE__;
  S.rep = __REP__;
  S.act = __ACTIONS__;
  S.cur = -1;
  S.lastT = -1;
  S.apply();
  return true;

  function installLearning(S) {
    function pageVideo() {
      var list = Array.prototype.slice.call(document.querySelectorAll('video'));
      var playing = list.filter(function(item) { return !item.paused && !item.ended; })[0];
      var ready = list.filter(function(item) { return item.readyState > 0; })[0];
      return playing || ready || list[0] || null;
    }
    function startPlaying(video) {
      var request = video.play();
      if (request && request.catch) request.catch(function() {});
    }
    // Small message on top of the video. In full screen only the full screen element is visible.
    function toast(text) {
      try {
        var parent = document.fullscreenElement || document.webkitFullscreenElement || document.body;
        var box = document.getElementById('dsl-toast');
        if (!box) {
          box = document.createElement('div');
          box.id = 'dsl-toast';
          box.style.cssText = 'position:fixed;left:50%;top:14%;transform:translateX(-50%);' +
            'background:rgba(0,0,0,0.72);color:#fff;font:600 14px sans-serif;padding:6px 14px;' +
            'border-radius:16px;z-index:2147483647;pointer-events:none;';
        }
        if (box.parentNode !== parent) parent.appendChild(box);
        box.textContent = text;
        box.style.display = 'block';
        clearTimeout(S.toastTimer);
        S.toastTimer = setTimeout(function() { box.style.display = 'none'; }, 900);
      } catch (e) {}
    }
    // Hides YouTube's centre buttons (previous, play, next), pause overlay and gradients so the
    // subtitles stay readable. Only while tap to play or pause is on, so you can always resume.
    function applyHide() {
      var style = document.getElementById('dsl-style');
      if (!style) {
        style = document.createElement('style');
        style.id = 'dsl-style';
        var rules = [
          '.player-controls-middle', '.player-controls-background', '.ytp-pause-overlay',
          '.ytp-pause-overlay-container', '.ytp-large-play-button', '.ytp-scrim',
          '.ytp-gradient-top', '.ytp-gradient-bottom', '.ytp-cards-teaser', '.ytp-ce-element'
        ].map(function(item) { return 'html.dsl-hide ' + item; });
        style.textContent = rules.join(',') + '{display:none !important;pointer-events:none !important;}';
        (document.head || document.documentElement).appendChild(style);
      }
      document.documentElement.classList.toggle('dsl-hide', !!(S.hide && S.tap));
    }
    // Index of the last line that starts at or before the time, or -1 before the first line.
    function lineAt(time) {
      var lines = S.segs;
      var low = 0;
      var high = lines.length - 1;
      var found = -1;
      while (low <= high) {
        var mid = (low + high) >> 1;
        if (lines[mid][0] <= time + 0.05) { found = mid; low = mid + 1; } else { high = mid - 1; }
      }
      return found;
    }
    function goToLine(step) {
      var video = pageVideo();
      if (!video || !S.segs.length) return;
      var base = S.cur >= 0 ? S.cur : lineAt(video.currentTime);
      if (base < 0) base = step > 0 ? -1 : 0;
      var target = base + step;
      if (target < 0 || target >= S.segs.length) return;
      S.cur = target;
      video.currentTime = S.segs[target][0];
      S.lastT = video.currentTime;
      startPlaying(video);
      toast('Line ' + (target + 1) + '/' + S.segs.length);
    }
    function repeatLine() {
      var video = pageVideo();
      if (!video || !S.segs.length) return;
      var index = S.cur >= 0 ? S.cur : lineAt(video.currentTime);
      if (index < 0) index = 0;
      S.cur = index;
      video.currentTime = S.segs[index][0];
      S.lastT = video.currentTime;
      startPlaying(video);
      toast('Replaying line ' + (index + 1));
    }
    function toggleVideo() {
      var video = pageVideo();
      if (!video) return;
      if (video.paused) startPlaying(video); else video.pause();
    }
    function screenshot() {
      var video = pageVideo();
      if (!video || !video.videoWidth || !video.videoHeight) { toast('No picture to capture'); return; }
      var url = null;
      try {
        var canvas = document.createElement('canvas');
        canvas.width = video.videoWidth;
        canvas.height = video.videoHeight;
        canvas.getContext('2d').drawImage(video, 0, 0, canvas.width, canvas.height);
        url = canvas.toDataURL('image/jpeg', 0.92);
      } catch (e) {
        toast('Screenshot blocked by the video');
        return;
      }
      var name = 'dualsub_' + Date.now() + '.jpg';
      try {
        if (window.DualSubShot && window.DualSubShot.postMessage) {
          window.DualSubShot.postMessage(name + '|' + url);
          return;
        }
        toast('Screenshots are not supported by this WebView');
      } catch (e) {
        toast('Could not save screenshot');
      }
    }
    function bridge(name) {
      try {
        if (window.DualSubCmd && window.DualSubCmd.postMessage) { window.DualSubCmd.postMessage(name); return true; }
      } catch (e) {}
      return false;
    }
    function seekBy(seconds) {
      var video = pageVideo();
      if (!video) return;
      video.currentTime = Math.max(0, video.currentTime + seconds);
      S.lastT = video.currentTime;
      S.cur = -1;
      toast((seconds > 0 ? '+' : '') + seconds + ' s');
    }
    function changeSpeed(delta) {
      var video = pageVideo();
      if (!video) return;
      video.playbackRate = Math.min(2, Math.max(0.25, Math.round((video.playbackRate + delta) * 100) / 100));
      toast('Speed ' + video.playbackRate + 'x');
    }
    function command(name) {
      if (name === 'toggle') toggleVideo();
      else if (name === 'next') goToLine(1);
      else if (name === 'prev') goToLine(-1);
      else if (name === 'repeat') repeatLine();
      else if (name === 'shot') screenshot();
      else if (name === 'save') saveLine();
      else if (name === 'back5') seekBy(-5);
      else if (name === 'fwd5') seekBy(5);
      else if (name === 'slower') changeSpeed(-0.25);
      else if (name === 'faster') changeSpeed(0.25);
      else if (name === 'auto') { if (!bridge('auto')) { S.auto = !S.auto; toast(S.auto ? 'Auto pause on' : 'Auto pause off'); } }
      else if (name === 'rep') { if (!bridge('rep')) { S.rep = !S.rep; toast(S.rep ? 'Auto repeat on' : 'Auto repeat off'); } }
    }
    function saveLine() {
      var video = pageVideo();
      if (!video || !S.segs.length) { toast('No subtitle line to save'); return; }
      var index = S.cur >= 0 ? S.cur : lineAt(video.currentTime);
      if (index < 0) { toast('No subtitle line to save'); return; }
      if (!bridge('save:' + index)) toast('Saving is not supported by this WebView');
    }
    function perform(name) { if (name && name !== 'none') command(name); }
    function tick() {
      if (!S.segs.length) return;
      var video = pageVideo();
      if (!video) return;
      if (document.querySelector('.ad-showing')) { S.cur = -1; S.lastT = -1; return; }
      var time = video.currentTime;
      var jumped = S.lastT < 0 || Math.abs(time - S.lastT) > 1.0;
      S.lastT = time;
      if (video.seeking) return;
      if (S.rep) {
        // Auto repeat: stay on this line (a seek of more than a second picks the line you moved to).
        if (S.cur < 0 || jumped) S.cur = lineAt(time);
        if (video.paused || video.ended) return;
        var again = S.segs[S.cur];
        if (again && time >= again[1]) {
          video.currentTime = again[0];
          S.lastT = video.currentTime;
        }
        return;
      }
      if (!S.auto) { S.cur = lineAt(time); return; }
      if (S.cur < 0 || jumped) S.cur = lineAt(time);
      if (video.paused || video.ended) return;
      var line = S.segs[S.cur];
      if (!line) return;
      if (time >= line[1]) {
        video.pause();
        video.currentTime = line[0];
        S.lastT = video.currentTime;
      }
    }
    // Controls that must keep their own behaviour. Big overlays that happen to be buttons still count as video.
    var STRICT = '.ytp-chrome-bottom,.ytp-chrome-top,.ytp-popup,.ytp-settings-menu,.ytp-ce-element,' +
      '[role="dialog"],[role="slider"]';
    var SMALL = 'button,a,input,select,textarea,[role="button"]';
    function areaOf(box) { return box.width * box.height; }
    function contains(box, x, y) { return x >= box.left && x <= box.right && y >= box.top && y <= box.bottom; }
    // In full screen the player fills the screen and the picture sits inside black bars; touches on the bars count too.
    function fullscreenBox() {
      var element = document.fullscreenElement || document.webkitFullscreenElement ||
        document.querySelector('.html5-video-player.ytp-fullscreen');
      if (element && element.getBoundingClientRect) return element.getBoundingClientRect();
      var player = document.querySelector('.html5-video-player');
      if (player) {
        var box = player.getBoundingClientRect();
        if (box.width >= window.innerWidth * 0.9 && box.height >= window.innerHeight * 0.85) return box;
      }
      return null;
    }
    // The video, if a touch began on its picture or (in full screen) on the black bars around it,
    // and not on a control, the top strip or the seek bar area of the picture.
    function videoUnderTouch(start) {
      var video = pageVideo();
      if (!video || !video.getBoundingClientRect) return null;
      var picture = video.getBoundingClientRect();
      if (picture.width < 50 || picture.height < 50) return null;
      var screenBox = fullscreenBox();
      var onPicture = contains(picture, start.x, start.y);
      if (!onPicture && !(screenBox && contains(screenBox, start.x, start.y))) return null;
      if (onPicture && !screenBox) {
        var fraction = (start.y - picture.top) / picture.height;
        if (fraction < 0.08 || fraction > 0.82) return null;
      }
      var element = start.target;
      if (element && element.closest) {
        if (element.closest(STRICT)) return null;
        var small = element.closest(SMALL);
        var reference = onPicture ? picture : screenBox;
        if (small && areaOf(small.getBoundingClientRect()) < areaOf(reference) * 0.35) return null;
      }
      return video;
    }
    var touch = null;
    document.addEventListener('touchstart', function(event) {
      if (!event.touches || event.touches.length !== 1) { touch = null; return; }
      var point = event.touches[0];
      touch = { x: point.clientX, y: point.clientY, at: Date.now(), target: event.target, ok: undefined };
    }, true);
    // Once a drag starts on the video, keep YouTube's own swipe actions (exit full screen, scroll) from firing.
    document.addEventListener('touchmove', function(event) {
      if (!touch || !S.swipe) return;
      var point = event.touches && event.touches[0];
      if (!point) return;
      if (Math.abs(point.clientX - touch.x) < 20 && Math.abs(point.clientY - touch.y) < 20) return;
      if (touch.ok === undefined) touch.ok = !!videoUnderTouch(touch);
      if (touch.ok && event.cancelable) event.preventDefault();
    }, { capture: true, passive: false });
    document.addEventListener('touchend', function(event) {
      var start = touch;
      touch = null;
      if (!start || !(S.tap || S.swipe)) return;
      var point = event.changedTouches && event.changedTouches[0];
      if (!point) return;
      var video = videoUnderTouch(start);
      if (!video) return;
      var dx = point.clientX - start.x;
      var dy = point.clientY - start.y;
      var elapsed = Date.now() - start.at;
      var map = (S.act && S.act[fullscreenBox() ? 'full' : 'inline']) || {};
      if (S.swipe && elapsed < 900 && Math.abs(dx) >= 60 && Math.abs(dx) > 1.5 * Math.abs(dy)) {
        perform(map[dx > 0 ? 'right' : 'left']);
        return;
      }
      if (S.swipe && elapsed < 900 && Math.abs(dy) >= 60 && Math.abs(dy) > 1.5 * Math.abs(dx)) {
        perform(map[dy > 0 ? 'down' : 'up']);
        return;
      }
      if (S.tap && elapsed < 400 && Math.abs(dx) < 12 && Math.abs(dy) < 12) {
        if (map.tap === 'toggle') {
          // YouTube may already have toggled playback for this tap; only toggle if nothing changed.
          var wasPaused = video.paused;
          setTimeout(function() {
            if (video.paused === wasPaused) {
              if (video.paused) startPlaying(video); else video.pause();
            }
          }, 160);
        } else {
          perform(map.tap);
        }
      }
    }, true);
    function resetState() { touch = null; S.cur = -1; S.lastT = -1; applyHide(); }
    document.addEventListener('visibilitychange', resetState);
    window.addEventListener('focus', resetState);
    window.addEventListener('pageshow', resetState);
    S.tick = tick;
    S.go = goToLine;
    S.cmd = command;
    S.apply = applyHide;
    S.timer = setInterval(tick, 30);
  }
})();
    """.trimIndent()
