package bd.edu.ulab.library;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

/**
 * ULAB Smart Library — Android app.
 * Shows the library app page (assets/index.html) and gives it a voice:
 * speech recognition (voice search, voice commands) and text-to-speech (read aloud),
 * in English and Bangla, through the JavaScript object window.ULABVoice.
 * Links to websites, phone numbers and email open in the phone's own apps.
 */
public class MainActivity extends Activity {

    private static final String HOME = "file:///android_asset/index.html";
    /** v143: the app page is read from GitHub Pages, so updates reach every phone without a new APK; the copy inside the APK is used offline */
    private static final String APP_BASE = "https://azbhuiyan.github.io/ulab-smart-library/";
    private static final String APP_URL = APP_BASE + "app/src/main/assets/index.html";
    private static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36 ULABSmartLibrary";
    private volatile String pageUrl = "";
    private boolean usingLocal = false;
    private boolean pageLoaded = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private static final int REQ_MIC = 701;

    private WebView web;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private SpeechRecognizer recognizer;
    private String pendingLang = "en-IN";
    private volatile String lastUtterance = "";
    private int utteranceCount = 0;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0A1633"));
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setTextZoom(100);
        allowWebReads(s);

        web.addJavascriptInterface(new VoiceBridge(), "ULABVoice");
        prefs = getSharedPreferences("ulab", Context.MODE_PRIVATE);
        web.addJavascriptInterface(new NetBridge(), "ULABNet");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("file:") || url.startsWith(APP_BASE)) return false;
                openOutside(url);
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                pageUrl = url == null ? "" : url;
                pageLoaded = false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageUrl = url == null ? "" : url;
                pageLoaded = true;
            }

            /* the online page could not be opened: use the copy inside the app */
            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) useLocal();
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (request.isForMainFrame() && response.getStatusCode() >= 400) useLocal();
            }
        });

        // links that open in a new window (target="_blank", window.open) go to the phone's browser or app
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                WebView catcher = new WebView(MainActivity.this);
                catcher.setWebViewClient(new WebViewClient() {
                    private boolean done = false;

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                        if (!done) {
                            done = true;
                            openOutside(request.getUrl().toString());
                        }
                        return true;
                    }

                    @Override
                    public void onPageStarted(WebView v, String url, Bitmap favicon) {
                        if (!done && url != null && !url.equals("about:blank")) {
                            done = true;
                            v.stopLoading();
                            openOutside(url);
                        }
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(catcher);
                resultMsg.sendToTarget();
                return true;
            }
        });

        tts = new TextToSpeech(this, status -> {
            ttsReady = (status == TextToSpeech.SUCCESS);
            if (ttsReady) {
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    // v100: tell the page which sentence (and below, which word) is being spoken, so pause/resume keeps the exact place
                    @Override public void onStart(String id) { if (id.indexOf('_') > 0) js("window.__ulabVoiceAt&&window.__ulabVoiceAt(" + JSONObject.quote(id) + ",-1)"); }
                    @Override public void onRangeStart(String id, int start, int end, int frame) { if (id.indexOf('_') > 0) js("window.__ulabVoiceAt&&window.__ulabVoiceAt(" + JSONObject.quote(id) + "," + start + ")"); }
                    @Override public void onDone(String id) { if (id.equals(lastUtterance)) js("window.__ulabVoiceEnd&&window.__ulabVoiceEnd()"); }
                    @Override public void onError(String id) { if (id.equals(lastUtterance)) js("window.__ulabVoiceEnd&&window.__ulabVoiceEnd()"); }
                    @Override public void onStop(String id, boolean interrupted) { }
                });
            }
        });

        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else if (online()) {
            web.loadUrl(APP_URL);
            // a very slow connection: after 20 seconds open the copy inside the app instead
            ui.postDelayed(() -> { if (!pageLoaded && pageUrl.startsWith(APP_BASE)) useLocal(); }, 20000);
        } else useLocal();
    }

    private void useLocal() {
        if (usingLocal || web == null) return;
        usingLocal = true;
        ui.post(() -> { if (web != null) { web.stopLoading(); web.loadUrl(HOME); } });
    }

    @SuppressWarnings("deprecation")
    private boolean online() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Exception e) {
            return true;
        }
    }

    /** lets the page read the library website's News, Events and Time Schedule pages directly */
    @SuppressWarnings("deprecation")
    private void allowWebReads(WebSettings s) {
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setAllowFileAccessFromFileURLs(true);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    /** open a website, phone number or email address in the phone's own app */
    private void openOutside(String url) {
        try {
            Intent i;
            if (url.startsWith("tel:")) i = new Intent(Intent.ACTION_DIAL, Uri.parse(url));
            else if (url.startsWith("mailto:")) i = new Intent(Intent.ACTION_SENDTO, Uri.parse(url));
            else if (url.startsWith("intent:")) i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
            else i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            js("window.pop&&pop('','<div class=\"card\">'+" + JSONObject.quote("No app on this phone can open this link.") + "+'</div>')");
        } catch (Exception ignored) {
        }
    }

    /** run JavaScript in the page */
    private void js(final String code) {
        runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    /** Android back button: the page goes back a screen; on the Home screen the app closes */
    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        web.evaluateJavascript("(window.ulabBack&&window.ulabBack())?'1':'0'", value -> {
            if (!"\"1\"".equals(value)) MainActivity.super.onBackPressed();
        });
    }

    // ---------------- speech recognition ----------------

    private void startListening(String lang) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            js("window.__ulabVoiceCb&&__ulabVoiceCb.error('language-not-supported');window.__ulabVoiceCb&&__ulabVoiceCb.end()");
            return;
        }
        if (recognizer != null) {
            recognizer.destroy();
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onEvent(int eventType, Bundle params) { }

            @Override
            public void onError(int error) {
                String code;
                switch (error) {
                    case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: code = "not-allowed"; break;
                    case SpeechRecognizer.ERROR_NO_MATCH:
                    case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: code = "no-speech"; break;
                    case SpeechRecognizer.ERROR_NETWORK:
                    case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                    case SpeechRecognizer.ERROR_SERVER: code = "network"; break;
                    case SpeechRecognizer.ERROR_AUDIO: code = "audio-capture"; break;
                    case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: code = "busy"; break;
                    default: code = "error";
                }
                js("window.__ulabVoiceCb&&__ulabVoiceCb.error(" + JSONObject.quote(code) + ");window.__ulabVoiceCb&&__ulabVoiceCb.end()");
            }

            @Override
            public void onPartialResults(Bundle partial) {
                send(partial, false);
            }

            @Override
            public void onResults(Bundle results) {
                send(results, true);
                js("window.__ulabVoiceCb&&__ulabVoiceCb.end()");
            }

            private void send(Bundle b, boolean fin) {
                ArrayList<String> list = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list == null || list.isEmpty()) {
                    if (fin) js("window.__ulabVoiceCb&&__ulabVoiceCb.error('no-speech')");
                    return;
                }
                JSONArray a = new JSONArray();
                for (String x : list) a.put(x);
                js("window.__ulabVoiceCb&&__ulabVoiceCb.result(" + JSONObject.quote(a.toString()) + "," + fin + ")");
            }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        recognizer.startListening(i);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_MIC) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startListening(pendingLang);
        } else {
            js("window.__ulabVoiceCb&&__ulabVoiceCb.error('not-allowed');window.__ulabVoiceCb&&__ulabVoiceCb.end()");
        }
    }

    // ---------------- the bridge the page uses: window.ULABVoice ----------------

    private class VoiceBridge {

        @JavascriptInterface
        public boolean canListen() {
            return SpeechRecognizer.isRecognitionAvailable(MainActivity.this);
        }

        @JavascriptInterface
        public boolean canSpeak() {
            return ttsReady;
        }

        /** all text-to-speech voices on the phone, as JSON: [{name, lang, network, notInstalled}] */
        @JavascriptInterface
        public String voices() {
            JSONArray a = new JSONArray();
            if (!ttsReady) return a.toString();
            try {
                Set<Voice> set = tts.getVoices();
                if (set == null) return a.toString();
                for (Voice v : set) {
                    JSONObject o = new JSONObject();
                    o.put("name", v.getName());
                    o.put("lang", v.getLocale().toLanguageTag());
                    o.put("network", v.isNetworkConnectionRequired());
                    Set<String> f = v.getFeatures();
                    o.put("notInstalled", f != null && f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED));
                    a.put(o);
                }
            } catch (Exception ignored) {
            }
            return a.toString();
        }

        @JavascriptInterface
        public void listen(final String lang) {
            runOnUiThread(() -> {
                if (tts != null) tts.stop();
                pendingLang = lang;
                if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                } else {
                    startListening(lang);
                }
            });
        }

        @JavascriptInterface
        public void stopListening() {
            runOnUiThread(() -> { if (recognizer != null) recognizer.cancel(); });
        }

        /**
         * speak one sentence.
         * lang: "en-IN", "bn-BD" … ; voice: a voice name from voices() or "" for the language's default voice;
         * flush: true for the first sentence (stops anything still speaking); last: true for the final sentence.
         */
        @JavascriptInterface
        public void speak(final String text, final String lang, final String voice, final float rate, final float pitch, final boolean flush, final boolean last) {
            runOnUiThread(() -> {
                if (!ttsReady || text == null) { if (last) js("window.__ulabVoiceEnd&&window.__ulabVoiceEnd()"); return; }
                Voice chosen = null;
                if (voice != null && !voice.isEmpty()) {
                    try {
                        for (Voice v : tts.getVoices()) if (v.getName().equals(voice)) { chosen = v; break; }
                    } catch (Exception ignored) { }
                }
                if (chosen != null) tts.setVoice(chosen);
                else tts.setLanguage(Locale.forLanguageTag(lang));
                tts.setSpeechRate(rate);
                tts.setPitch(pitch);
                String id = "u" + (++utteranceCount);
                if (last) lastUtterance = id;
                Bundle params = new Bundle();
                params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
                tts.speak(text, flush ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, params, id);
            });
        }

        /**
         * v97: speak one planned utterance with its own pitch, pace and loudness,
         * after a planned pause (pauseBeforeMs of silence) — used by the page's speech planner.
         */
        @JavascriptInterface
        public void speakEx(final String text, final String lang, final String voice, final float rate, final float pitch,
                            final float volume, final int pauseBeforeMs, final boolean flush, final boolean last) {
            runOnUiThread(() -> {
                if (!ttsReady || text == null) { if (last) js("window.__ulabVoiceEnd&&window.__ulabVoiceEnd()"); return; }
                Voice chosen = null;
                if (voice != null && !voice.isEmpty()) {
                    try {
                        for (Voice v : tts.getVoices()) if (v.getName().equals(voice)) { chosen = v; break; }
                    } catch (Exception ignored) { }
                }
                if (chosen != null) tts.setVoice(chosen);
                else tts.setLanguage(Locale.forLanguageTag(lang));
                tts.setSpeechRate(rate);
                tts.setPitch(pitch);
                int queue = flush ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
                if (pauseBeforeMs > 0) {
                    tts.playSilentUtterance(pauseBeforeMs, queue, "p" + (++utteranceCount));
                    queue = TextToSpeech.QUEUE_ADD;
                }
                String id = "u" + (++utteranceCount);
                if (last) lastUtterance = id;
                Bundle params = new Bundle();
                params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, Math.max(0f, Math.min(1f, volume)));
                tts.speak(text, queue, params, id);
            });
        }

        /** v100: like speakEx, with the page's own id for the utterance ("<run>_<index>") so progress can be reported back */
        @JavascriptInterface
        public void speakTag(final String text, final String lang, final String voice, final float rate, final float pitch,
                             final float volume, final int pauseBeforeMs, final boolean flush, final boolean last, final String tag) {
            runOnUiThread(() -> {
                if (!ttsReady || text == null) { if (last) js("window.__ulabVoiceEnd&&window.__ulabVoiceEnd()"); return; }
                Voice chosen = null;
                if (voice != null && !voice.isEmpty()) {
                    try {
                        for (Voice v : tts.getVoices()) if (v.getName().equals(voice)) { chosen = v; break; }
                    } catch (Exception ignored) { }
                }
                if (chosen != null) tts.setVoice(chosen);
                else tts.setLanguage(Locale.forLanguageTag(lang));
                tts.setSpeechRate(rate);
                tts.setPitch(pitch);
                int queue = flush ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
                if (pauseBeforeMs > 0) {
                    tts.playSilentUtterance(pauseBeforeMs, queue, "p" + (++utteranceCount));
                    queue = TextToSpeech.QUEUE_ADD;
                }
                String id = (tag == null || tag.isEmpty()) ? "u" + (++utteranceCount) : tag;
                if (last) lastUtterance = id;
                Bundle params = new Bundle();
                params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, Math.max(0f, Math.min(1f, volume)));
                tts.speak(text, queue, params, id);
            });
        }

        @JavascriptInterface
        public void stopSpeaking() {
            runOnUiThread(() -> { if (tts != null) tts.stop(); });
        }
    }

    // ---------------- v143: window.ULABNet — web reads and a small store for the page ----------------

    private class NetBridge {

        private boolean trusted() {
            String u = pageUrl;
            return u.startsWith("file:///android_asset/") || u.startsWith(APP_BASE);
        }

        /** read a web address from the phone itself (no browser cross-site blocking); the answer goes to window.__ulabNetCb(id, status, text) */
        @JavascriptInterface
        public void request(final int id, final String url, final String method, final String body, final String contentType) {
            if (!trusted() || url == null || !(url.startsWith("https://") || url.startsWith("http://"))) {
                js("window.__ulabNetCb&&window.__ulabNetCb(" + id + ",0,'')");
                return;
            }
            new Thread(() -> {
                int status = 0;
                String text = "";
                try {
                    String u = url;
                    String m = (method == null || method.isEmpty()) ? "GET" : method.toUpperCase(Locale.ROOT);
                    String b = body;
                    for (int hop = 0; hop < 6; hop++) {
                        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                        c.setInstanceFollowRedirects(false);
                        c.setConnectTimeout(15000);
                        c.setReadTimeout(25000);
                        c.setRequestProperty("User-Agent", UA);
                        c.setRequestProperty("Accept", "*/*");
                        c.setRequestMethod(m);
                        if ("POST".equals(m)) {
                            byte[] data = (b == null ? "" : b).getBytes(StandardCharsets.UTF_8);
                            c.setDoOutput(true);
                            c.setRequestProperty("Content-Type", (contentType == null || contentType.isEmpty()) ? "text/plain;charset=utf-8" : contentType);
                            c.setFixedLengthStreamingMode(data.length);
                            try (OutputStream os = c.getOutputStream()) { os.write(data); }
                        }
                        int code = c.getResponseCode();
                        if (code >= 300 && code < 400) {
                            String loc = c.getHeaderField("Location");
                            c.disconnect();
                            if (loc == null) break;
                            u = new URL(new URL(u), loc).toString();
                            if (code != 307 && code != 308) { m = "GET"; b = null; }
                            continue;
                        }
                        status = code;
                        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                        text = in == null ? "" : readAll(in, charsetOf(c.getContentType()));
                        c.disconnect();
                        break;
                    }
                } catch (Exception e) {
                    status = 0;
                    text = "";
                }
                js("window.__ulabNetCb&&window.__ulabNetCb(" + id + "," + status + "," + JSONObject.quote(text) + ")");
            }).start();
        }

        @JavascriptInterface
        public String getItem(String key) {
            return trusted() && key != null ? prefs.getString(key, "") : "";
        }

        @JavascriptInterface
        public void setItem(String key, String value) {
            if (!trusted() || key == null) return;
            if (value == null || value.isEmpty()) prefs.edit().remove(key).apply();
            else prefs.edit().putString(key, value).apply();
        }
    }

    private static Charset charsetOf(String contentType) {
        try {
            if (contentType != null) {
                for (String part : contentType.split(";")) {
                    String p = part.trim();
                    if (p.toLowerCase(Locale.ROOT).startsWith("charset=")) return Charset.forName(p.substring(8).replace("\"", "").trim());
                }
            }
        } catch (Exception ignored) { }
        return StandardCharsets.UTF_8;
    }

    private static String readAll(InputStream in, Charset cs) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        long total = 0;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            total += n;
            if (total > 8 * 1024 * 1024) break;
        }
        in.close();
        return new String(out.toByteArray(), cs);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (recognizer != null) recognizer.cancel();
    }

    @Override
    protected void onDestroy() {
        if (recognizer != null) recognizer.destroy();
        if (tts != null) { tts.stop(); tts.shutdown(); }
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }
}
