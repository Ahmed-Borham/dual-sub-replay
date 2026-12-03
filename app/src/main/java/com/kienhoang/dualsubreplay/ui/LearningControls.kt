package com.kienhoang.dualsubreplay.ui

import android.content.SharedPreferences
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kienhoang.dualsubreplay.data.SubtitleSegment
import kotlin.math.abs

internal const val AUTO_PAUSE_PREFERENCE = "learning_auto_pause"
internal const val TAP_PLAY_PAUSE_PREFERENCE = "learning_tap_play_pause"
internal const val SWIPE_LINES_PREFERENCE = "learning_swipe_lines"
internal const val HIDE_CONTROLS_PREFERENCE = "learning_hide_controls"
private const val LEARNING_PREFERENCES_NAME = "dual_sub_preferences"

/** Auto pause waits this long after the last spoken word so the word is not cut off. */
private const val AUTO_PAUSE_TAIL_MS = 200L

/** Minimum drag distance (in pixels) before a swipe on the transcript panel counts. */
private const val PANEL_SWIPE_DISTANCE = 80f

@Composable
private fun rememberLearningFlag(key: String): State<Boolean> {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0) }
    val flag = remember(preferences, key) { mutableStateOf(preferences.getBoolean(key, true)) }
    DisposableEffect(preferences, key) {
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, changedKey ->
                if (changedKey == key) flag.value = sharedPreferences.getBoolean(key, true)
            }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return flag
}

/**
 * Sends the subtitle line times and the switches (auto pause, tap to play or pause, swipe gestures,
 * hide player buttons) to the YouTube page. The page script does the pausing and touch handling.
 */
@Composable
internal fun BindLearningControls(
    segments: List<SubtitleSegment>,
    videoId: String?,
    controller: YouTubeWebController,
) {
    val autoPause by rememberLearningFlag(AUTO_PAUSE_PREFERENCE)
    val tapPlayPause by rememberLearningFlag(TAP_PLAY_PAUSE_PREFERENCE)
    val swipeLines by rememberLearningFlag(SWIPE_LINES_PREFERENCE)
    val hideControls by rememberLearningFlag(HIDE_CONTROLS_PREFERENCE)
    LaunchedEffect(
        videoId,
        segments.size,
        segments.firstOrNull()?.startMs,
        segments.lastOrNull()?.endMs,
        autoPause,
        tapPlayPause,
        swipeLines,
        hideControls,
    ) {
        controller.configureLearning(
            webLearningControlsScript(segments, autoPause, tapPlayPause, swipeLines, hideControls),
        )
    }
}

@Composable
internal fun LearningControlsSettings() {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(LEARNING_PREFERENCES_NAME, 0) }
    val autoPause by rememberLearningFlag(AUTO_PAUSE_PREFERENCE)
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
        title = "Tap video to play or pause",
        description = "One tap on the video toggles playback.",
        checked = tapPlayPause,
        onCheckedChange = { preferences.edit().putBoolean(TAP_PLAY_PAUSE_PREFERENCE, it).apply() },
        testTag = "learning_tap_play_pause_switch",
    )
    SettingsSwitchRow(
        title = "Swipe video to change line",
        description =
            "Right: previous line. Left: next line. Down: repeat the line. Up: screenshot.",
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
    S = window.__dualSubLearning = { segs: [], cur: -1, lastT: -1, auto: false, tap: false, swipe: false, hide: false };
    installLearning(S);
  }
  S.segs = __SEGMENTS__;
  S.auto = __AUTO__;
  S.tap = __TAP__;
  S.swipe = __SWIPE__;
  S.hide = __HIDE__;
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
    function command(name) {
      if (name === 'toggle') toggleVideo();
      else if (name === 'next') goToLine(1);
      else if (name === 'prev') goToLine(-1);
      else if (name === 'repeat') repeatLine();
      else if (name === 'shot') screenshot();
      else if (name === 'auto') { S.auto = !S.auto; toast(S.auto ? 'Auto pause on' : 'Auto pause off'); }
    }
    function tick() {
      if (!S.segs.length) return;
      var video = pageVideo();
      if (!video) return;
      if (document.querySelector('.ad-showing')) { S.cur = -1; S.lastT = -1; return; }
      var time = video.currentTime;
      var jumped = S.lastT < 0 || Math.abs(time - S.lastT) > 1.0;
      S.lastT = time;
      if (video.seeking) return;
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
      if (S.swipe && elapsed < 900 && Math.abs(dx) >= 60 && Math.abs(dx) > 1.5 * Math.abs(dy)) {
        goToLine(dx > 0 ? -1 : 1);
        return;
      }
      if (S.swipe && elapsed < 900 && Math.abs(dy) >= 60 && Math.abs(dy) > 1.5 * Math.abs(dx)) {
        if (dy > 0) repeatLine(); else screenshot();
        return;
      }
      if (S.tap && elapsed < 400 && Math.abs(dx) < 12 && Math.abs(dy) < 12) {
        // YouTube may already have toggled playback for this tap; only toggle if nothing changed.
        var wasPaused = video.paused;
        setTimeout(function() {
          if (video.paused === wasPaused) {
            if (video.paused) startPlaying(video); else video.pause();
          }
        }, 160);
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
