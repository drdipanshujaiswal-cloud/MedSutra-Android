package com.dipanshu.neet2027;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bridges Web Speech Synthesis (window.speechSynthesis) to Android's native
 * TextToSpeech engine, since stock Android WebView frequently returns no voices
 * or treats speechSynthesis.speak() as a no-op.
 */
public class TtsBridge implements TextToSpeech.OnInitListener {

    private static final class PendingUtterance {
        final String id;
        final String text;
        final String lang;
        final float rate;
        final float pitch;
        final float volume;
        final String voiceName;

        PendingUtterance(String id, String text, String lang, float rate, float pitch, float volume, String voiceName) {
            this.id = id;
            this.text = text;
            this.lang = lang;
            this.rate = rate;
            this.pitch = pitch;
            this.volume = volume;
            this.voiceName = voiceName;
        }
    }

    private final WeakReference<WebView> webViewRef;
    private final Object queueLock = new Object();
    private final Deque<PendingUtterance> pendingBeforeInit = new ArrayDeque<>();
    private final AtomicInteger activeUtterances = new AtomicInteger(0);

    private volatile TextToSpeech tts;
    private volatile boolean ready = false;
    private volatile boolean initFailed = false;
    private volatile boolean destroyed = false;

    public TtsBridge(Context context, WebView webView) {
        this.webViewRef = new WeakReference<>(webView);
        try {
            this.tts = new TextToSpeech(context.getApplicationContext(), this);
        } catch (Throwable t) {
            this.initFailed = true;
        }
    }

    @Override
    public void onInit(int status) {
        if (destroyed) {
            shutdown();
            return;
        }
        TextToSpeech engine = this.tts;
        if (status == TextToSpeech.SUCCESS && engine != null) {
            engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    dispatchEvent(utteranceId, "start", null);
                }

                @Override
                public void onDone(String utteranceId) {
                    decrementActiveCount();
                    dispatchEvent(utteranceId, "end", null);
                }

                @Override
                @SuppressWarnings("deprecation")
                public void onError(String utteranceId) {
                    decrementActiveCount();
                    dispatchEvent(utteranceId, "error", "synthesis-failed");
                }

                @Override
                public void onError(String utteranceId, int errorCode) {
                    decrementActiveCount();
                    dispatchEvent(utteranceId, "error", mapErrorCode(errorCode));
                }

                @Override
                public void onStop(String utteranceId, boolean interrupted) {
                    decrementActiveCount();
                    dispatchEvent(utteranceId, interrupted ? "end" : "end", null);
                }
            });

            ready = true;
            dispatchVoicesChanged();
            flushPendingQueue();
        } else {
            initFailed = true;
            clearPendingWithError("synthesis-unavailable");
        }
    }

    private void decrementActiveCount() {
        int updated = activeUtterances.decrementAndGet();
        if (updated < 0) {
            activeUtterances.set(0);
        }
    }

    private String mapErrorCode(int errorCode) {
        switch (errorCode) {
            case TextToSpeech.ERROR_NETWORK:
            case TextToSpeech.ERROR_NETWORK_TIMEOUT:
                return "network";
            case TextToSpeech.ERROR_SYNTHESIS:
                return "synthesis-failed";
            case TextToSpeech.ERROR_INVALID_REQUEST:
                return "invalid-argument";
            case TextToSpeech.ERROR_NOT_INSTALLED_YET:
                return "language-unavailable";
            default:
                return "synthesis-failed";
        }
    }

    private void flushPendingQueue() {
        while (true) {
            PendingUtterance next;
            synchronized (queueLock) {
                next = pendingBeforeInit.pollFirst();
            }
            if (next == null) {
                break;
            }
            speakInternal(next);
        }
    }

    private void clearPendingWithError(String errorReason) {
        while (true) {
            PendingUtterance next;
            synchronized (queueLock) {
                next = pendingBeforeInit.pollFirst();
            }
            if (next == null) {
                break;
            }
            dispatchEvent(next.id, "error", errorReason);
        }
    }

    private void dispatchEvent(String id, String type, String error) {
        WebView webView = webViewRef.get();
        if (webView == null || destroyed) {
            return;
        }
        String idJson = JSONObject.quote(id != null ? id : "");
        String typeJson = JSONObject.quote(type);
        String errJson = error != null ? JSONObject.quote(error) : "null";
        String script = "if (window.__androidTtsEvent) { window.__androidTtsEvent("
                + idJson + "," + typeJson + "," + errJson + "); }";
        webView.post(() -> {
            WebView target = webViewRef.get();
            if (target != null && !destroyed) {
                target.evaluateJavascript(script, null);
            }
        });
    }

    private void dispatchVoicesChanged() {
        WebView webView = webViewRef.get();
        if (webView == null || destroyed) {
            return;
        }
        String script = "if (window.__androidTtsVoicesChanged) { window.__androidTtsVoicesChanged(); }";
        webView.post(() -> {
            WebView target = webViewRef.get();
            if (target != null && !destroyed) {
                target.evaluateJavascript(script, null);
            }
        });
    }

    @JavascriptInterface
    public boolean isReady() {
        return ready;
    }

    @JavascriptInterface
    public boolean isSpeaking() {
        TextToSpeech engine = this.tts;
        if (!ready || engine == null) {
            return false;
        }
        try {
            return engine.isSpeaking() || activeUtterances.get() > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    @JavascriptInterface
    public String getVoicesJson() {
        JSONArray array = new JSONArray();
        TextToSpeech engine = this.tts;
        if (!ready || engine == null) {
            return array.toString();
        }
        try {
            Set<Voice> voices = engine.getVoices();
            Voice defaultVoice = engine.getDefaultVoice();
            String defaultName = defaultVoice != null ? defaultVoice.getName() : "";

            if (voices != null && !voices.isEmpty()) {
                for (Voice v : voices) {
                    if (v == null || v.getLocale() == null) {
                        continue;
                    }
                    JSONObject obj = new JSONObject();
                    obj.put("name", v.getName());
                    obj.put("lang", v.getLocale().toLanguageTag());
                    obj.put("voiceURI", v.getName());
                    obj.put("localService", !v.isNetworkConnectionRequired());
                    obj.put("default", v.getName().equals(defaultName));
                    array.put(obj);
                }
            }

            if (array.length() == 0) {
                Locale locale = Locale.getDefault();
                JSONObject obj = new JSONObject();
                obj.put("name", "Android Default (" + locale.getDisplayLanguage() + ")");
                obj.put("lang", locale.toLanguageTag());
                obj.put("voiceURI", "android-default");
                obj.put("localService", true);
                obj.put("default", true);
                array.put(obj);
            }
        } catch (JSONException | RuntimeException ignored) {
            // Return whatever valid voices were collected
        }
        return array.toString();
    }

    @JavascriptInterface
    public boolean speak(String id, String text, String lang, float rate, float pitch, float volume, String voiceName) {
        if (destroyed || text == null || text.trim().isEmpty()) {
            dispatchEvent(id, "end", null);
            return false;
        }
        if (initFailed) {
            dispatchEvent(id, "error", "synthesis-unavailable");
            return false;
        }

        PendingUtterance utterance = new PendingUtterance(
                id != null ? id : "u-" + System.nanoTime(),
                text,
                lang,
                rate,
                pitch,
                volume,
                voiceName
        );

        if (!ready) {
            synchronized (queueLock) {
                pendingBeforeInit.addLast(utterance);
            }
            return true;
        }

        return speakInternal(utterance);
    }

    private boolean speakInternal(PendingUtterance u) {
        TextToSpeech engine = this.tts;
        if (engine == null || destroyed) {
            dispatchEvent(u.id, "error", "synthesis-unavailable");
            return false;
        }
        try {
            boolean voiceApplied = false;
            if (u.voiceName != null && !u.voiceName.isEmpty()) {
                Set<Voice> voices = engine.getVoices();
                if (voices != null) {
                    for (Voice v : voices) {
                        if (v != null && u.voiceName.equals(v.getName())) {
                            engine.setVoice(v);
                            voiceApplied = true;
                            break;
                        }
                    }
                }
            }

            if (!voiceApplied && u.lang != null && !u.lang.trim().isEmpty()) {
                Locale requested = Locale.forLanguageTag(u.lang.trim());
                if (requested != null && !requested.getLanguage().isEmpty()) {
                    int langResult = engine.setLanguage(requested);
                    if (langResult == TextToSpeech.LANG_MISSING_DATA
                            || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        // Fall back to default locale instead of failing silently
                        engine.setLanguage(Locale.getDefault());
                    }
                }
            }

            float safeRate = Float.isFinite(u.rate) ? Math.max(0.25f, Math.min(4.0f, u.rate)) : 1.0f;
            float safePitch = Float.isFinite(u.pitch) ? Math.max(0.25f, Math.min(2.0f, u.pitch)) : 1.0f;
            float safeVolume = Float.isFinite(u.volume) ? Math.max(0.0f, Math.min(1.0f, u.volume)) : 1.0f;

            engine.setSpeechRate(safeRate);
            engine.setPitch(safePitch);

            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, safeVolume);

            activeUtterances.incrementAndGet();
            int result = engine.speak(u.text, TextToSpeech.QUEUE_ADD, params, u.id);
            if (result != TextToSpeech.SUCCESS) {
                decrementActiveCount();
                dispatchEvent(u.id, "error", "synthesis-failed");
                return false;
            }
            return true;
        } catch (Throwable t) {
            decrementActiveCount();
            dispatchEvent(u.id, "error", "synthesis-failed");
            return false;
        }
    }

    @JavascriptInterface
    public void stop() {
        synchronized (queueLock) {
            pendingBeforeInit.clear();
        }
        activeUtterances.set(0);
        TextToSpeech engine = this.tts;
        if (ready && engine != null) {
            try {
                engine.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    public void shutdown() {
        destroyed = true;
        ready = false;
        synchronized (queueLock) {
            pendingBeforeInit.clear();
        }
        activeUtterances.set(0);
        TextToSpeech engine = this.tts;
        this.tts = null;
        if (engine != null) {
            try {
                engine.stop();
                engine.shutdown();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * JavaScript polyfill that routes window.speechSynthesis and SpeechSynthesisUtterance
     * through AndroidTTS when the WebView lacks native Speech Synthesis or returns no voices.
     */
    public static String getPolyfillJs() {
        return "(function () {\n"
                + "  if (window.__androidTtsPolyfillInstalled) return;\n"
                + "  if (typeof window.AndroidTTS === 'undefined') return;\n"
                + "  window.__androidTtsPolyfillInstalled = true;\n"
                + "  var nativeSynth = window.speechSynthesis;\n"
                + "  function nativeHasVoices() {\n"
                + "    try {\n"
                + "      return !!(nativeSynth && typeof nativeSynth.getVoices === 'function' && nativeSynth.getVoices().length > 0);\n"
                + "    } catch (e) {\n"
                + "      return false;\n"
                + "    }\n"
                + "  }\n"
                + "  if (nativeHasVoices()) return;\n"
                + "\n"
                + "  var utterances = Object.create(null);\n"
                + "  var synthListeners = { voiceschanged: [] };\n"
                + "  var nextId = 1;\n"
                + "  var pausedState = false;\n"
                + "  var speakingState = false;\n"
                + "  var pendingCount = 0;\n"
                + "\n"
                + "  function makeEvent(type, extra) {\n"
                + "    var ev = { type: type, timeStamp: Date.now() };\n"
                + "    if (extra) {\n"
                + "      for (var k in extra) { if (Object.prototype.hasOwnProperty.call(extra, k)) ev[k] = extra[k]; }\n"
                + "    }\n"
                + "    return ev;\n"
                + "  }\n"
                + "\n"
                + "  function fireUtteranceEvent(u, type, errorCode) {\n"
                + "    if (!u) return;\n"
                + "    var ev = makeEvent(type, errorCode ? { error: errorCode, utterance: u } : { utterance: u });\n"
                + "    var handler = u['on' + type];\n"
                + "    if (typeof handler === 'function') {\n"
                + "      try { handler.call(u, ev); } catch (e) {}\n"
                + "    }\n"
                + "    if (u._listeners && u._listeners[type]) {\n"
                + "      u._listeners[type].slice().forEach(function (fn) {\n"
                + "        try { fn.call(u, ev); } catch (e) {}\n"
                + "      });\n"
                + "    }\n"
                + "  }\n"
                + "\n"
                + "  function fireVoicesChanged() {\n"
                + "    var ev = makeEvent('voiceschanged');\n"
                + "    if (typeof bridgeSynth.onvoiceschanged === 'function') {\n"
                + "      try { bridgeSynth.onvoiceschanged.call(bridgeSynth, ev); } catch (e) {}\n"
                + "    }\n"
                + "    synthListeners.voiceschanged.slice().forEach(function (fn) {\n"
                + "      try { fn.call(bridgeSynth, ev); } catch (e) {}\n"
                + "    });\n"
                + "  }\n"
                + "\n"
                + "  function AndroidUtterance(text) {\n"
                + "    this.text = text === undefined ? '' : String(text);\n"
                + "    this.lang = '';\n"
                + "    this.voice = null;\n"
                + "    this.volume = 1;\n"
                + "    this.rate = 1;\n"
                + "    this.pitch = 1;\n"
                + "    this.onstart = null;\n"
                + "    this.onend = null;\n"
                + "    this.onerror = null;\n"
                + "    this.onpause = null;\n"
                + "    this.onresume = null;\n"
                + "    this.onmark = null;\n"
                + "    this.onboundary = null;\n"
                + "    this._listeners = {};\n"
                + "  }\n"
                + "  AndroidUtterance.prototype.addEventListener = function (type, fn) {\n"
                + "    if (typeof fn !== 'function') return;\n"
                + "    if (!this._listeners[type]) this._listeners[type] = [];\n"
                + "    if (this._listeners[type].indexOf(fn) === -1) this._listeners[type].push(fn);\n"
                + "  };\n"
                + "  AndroidUtterance.prototype.removeEventListener = function (type, fn) {\n"
                + "    var arr = this._listeners[type];\n"
                + "    if (!arr) return;\n"
                + "    var idx = arr.indexOf(fn);\n"
                + "    if (idx !== -1) arr.splice(idx, 1);\n"
                + "  };\n"
                + "\n"
                + "  var bridgeSynth = {\n"
                + "    onvoiceschanged: null,\n"
                + "    get pending() { return pendingCount > 0; },\n"
                + "    get speaking() {\n"
                + "      try { return speakingState || window.AndroidTTS.isSpeaking(); } catch (e) { return speakingState; }\n"
                + "    },\n"
                + "    get paused() { return pausedState; },\n"
                + "    getVoices: function () {\n"
                + "      try {\n"
                + "        var raw = window.AndroidTTS.getVoicesJson();\n"
                + "        return raw ? JSON.parse(raw) : [];\n"
                + "      } catch (e) {\n"
                + "        return [];\n"
                + "      }\n"
                + "    },\n"
                + "    speak: function (utterance) {\n"
                + "      if (!utterance) return;\n"
                + "      pausedState = false;\n"
                + "      var id = 'att_' + (nextId++);\n"
                + "      utterances[id] = utterance;\n"
                + "      pendingCount++;\n"
                + "      var text = utterance.text === undefined ? '' : String(utterance.text);\n"
                + "      var lang = utterance.lang ? String(utterance.lang) : '';\n"
                + "      var rate = typeof utterance.rate === 'number' ? utterance.rate : 1.0;\n"
                + "      var pitch = typeof utterance.pitch === 'number' ? utterance.pitch : 1.0;\n"
                + "      var volume = typeof utterance.volume === 'number' ? utterance.volume : 1.0;\n"
                + "      var voiceName = (utterance.voice && utterance.voice.name) ? String(utterance.voice.name) : '';\n"
                + "      try {\n"
                + "        window.AndroidTTS.speak(id, text, lang, rate, pitch, volume, voiceName);\n"
                + "      } catch (e) {\n"
                + "        delete utterances[id];\n"
                + "        pendingCount = Math.max(0, pendingCount - 1);\n"
                + "        fireUtteranceEvent(utterance, 'error', 'synthesis-failed');\n"
                + "      }\n"
                + "    },\n"
                + "    cancel: function () {\n"
                + "      pausedState = false;\n"
                + "      speakingState = false;\n"
                + "      pendingCount = 0;\n"
                + "      utterances = Object.create(null);\n"
                + "      try { window.AndroidTTS.stop(); } catch (e) {}\n"
                + "    },\n"
                + "    pause: function () {\n"
                + "      pausedState = true;\n"
                + "      speakingState = false;\n"
                + "      try { window.AndroidTTS.stop(); } catch (e) {}\n"
                + "    },\n"
                + "    resume: function () {\n"
                + "      pausedState = false;\n"
                + "    },\n"
                + "    addEventListener: function (type, fn) {\n"
                + "      if (typeof fn !== 'function') return;\n"
                + "      if (!synthListeners[type]) synthListeners[type] = [];\n"
                + "      if (synthListeners[type].indexOf(fn) === -1) synthListeners[type].push(fn);\n"
                + "    },\n"
                + "    removeEventListener: function (type, fn) {\n"
                + "      var arr = synthListeners[type];\n"
                + "      if (!arr) return;\n"
                + "      var idx = arr.indexOf(fn);\n"
                + "      if (idx !== -1) arr.splice(idx, 1);\n"
                + "    }\n"
                + "  };\n"
                + "\n"
                + "  window.__androidTtsEvent = function (id, type, errorCode) {\n"
                + "    var u = utterances[id];\n"
                + "    if (type === 'start') {\n"
                + "      speakingState = true;\n"
                + "      pendingCount = Math.max(0, pendingCount - 1);\n"
                + "      fireUtteranceEvent(u, 'start');\n"
                + "    } else if (type === 'end' || type === 'error') {\n"
                + "      delete utterances[id];\n"
                + "      if (Object.keys(utterances).length === 0) {\n"
                + "        speakingState = false;\n"
                + "        pendingCount = 0;\n"
                + "      }\n"
                + "      fireUtteranceEvent(u, type, errorCode);\n"
                + "    }\n"
                + "  };\n"
                + "  window.__androidTtsVoicesChanged = fireVoicesChanged;\n"
                + "\n"
                + "  try {\n"
                + "    Object.defineProperty(window, 'speechSynthesis', { configurable: true, get: function () { return bridgeSynth; } });\n"
                + "  } catch (e) {\n"
                + "    window.speechSynthesis = bridgeSynth;\n"
                + "  }\n"
                + "  window.SpeechSynthesisUtterance = AndroidUtterance;\n"
                + "  try {\n"
                + "    if (window.AndroidTTS.isReady()) {\n"
                + "      setTimeout(fireVoicesChanged, 0);\n"
                + "    }\n"
                + "  } catch (e) {}\n"
                + "})();";
    }
}
