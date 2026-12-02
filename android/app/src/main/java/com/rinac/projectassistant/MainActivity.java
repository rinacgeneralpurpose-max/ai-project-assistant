package com.rinac.projectassistant;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.util.ArrayList;

public class MainActivity extends Activity {
    private static final String ORIGIN = "https://ai-project-assistant-0u1f.onrender.com";
    private static final int RECOGNIZE = 200;
    private static final int MIC_PERMISSION = 201;
    private WebView web;
    private PermissionRequest pendingMic;
    private String targetField = "guideAnswer";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(true);
        web.addJavascriptInterface(new VoiceBridge(), "RinacAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (!"https".equals(u.getScheme()) || !"ai-project-assistant-0u1f.onrender.com".equals(u.getHost())) {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                    return true;
                }
                return false;
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (url.startsWith(ORIGIN + "/activity")) {
                    // Dictation populates text only. Submission still requires explicit user review.
                    web.evaluateJavascript("(function(){var b=document.getElementById('guideMic');if(b){b.textContent='Android voice input';b.addEventListener('click',function(e){e.preventDefault();e.stopImmediatePropagation();RinacAndroid.dictate(document.getElementById('guideLanguage').value,'guideAnswer');},true);}var d=document.getElementById('dictate');if(d){d.textContent='Android voice input';d.addEventListener('click',function(e){e.preventDefault();e.stopImmediatePropagation();RinacAndroid.dictate(document.getElementById('voiceLanguage').value,'activityText');},true);}})();", null);
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) {
                if (!ORIGIN.equals(request.getOrigin().toString())) { request.deny(); return; }
                boolean audio = false;
                for (String resource : request.getResources()) if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) audio = true;
                if (!audio) { request.deny(); return; }
                runOnUiThread(() -> {
                    if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        pendingMic = request;
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION);
                    } else request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                });
            }
        });
        web.loadUrl(ORIGIN + "/activity");
    }

    public final class VoiceBridge {
        @JavascriptInterface public void dictate(String locale, String target) {
            runOnUiThread(() -> {
                targetField = "activityText".equals(target) ? "activityText" : "guideAnswer";
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN".equals(locale) ? "hi-IN" : "en-IN");
                intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your project update");
                if (intent.resolveActivity(getPackageManager()) == null) {
                    speechFailure("Speech service unavailable. Use Gboard microphone or type the update.");
                    return;
                }
                try { startActivityForResult(intent, RECOGNIZE); }
                catch (Exception e) { speechFailure("Speech input failed. Use Gboard or type your update."); }
            });
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != RECOGNIZE) return;
        if (result != RESULT_OK || data == null) { speechFailure("Speech not captured. You can type instead."); return; }
        ArrayList<String> choices = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (choices == null || choices.isEmpty()) { speechFailure("No speech recognized. You can type instead."); return; }
        String quoted = org.json.JSONObject.quote(choices.get(0));
        String id = org.json.JSONObject.quote(targetField);
        web.evaluateJavascript("(function(){var e=document.getElementById(" + id + ");if(e){e.value=(e.value?e.value+' ':'')+" + quoted + ";e.dispatchEvent(new Event('input',{bubbles:true}));e.focus();}var s=document.getElementById('guideStatus')||document.getElementById('speechStatus');if(s)s.textContent='Transcription inserted. Review before submitting.';})()", null);
    }

    private void speechFailure(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        String msg = org.json.JSONObject.quote(message);
        web.evaluateJavascript("(function(){var a=document.getElementById('guideStatus'),b=document.getElementById('speechStatus');if(a)a.textContent=" + msg + ";if(b)b.textContent=" + msg + ";})()", null);
    }

    @Override public void onRequestPermissionsResult(int req, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(req, permissions, results);
        if (req == MIC_PERMISSION && pendingMic != null) {
            PermissionRequest p = pendingMic;
            pendingMic = null;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) p.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            else p.deny();
        }
    }
    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }
    @Override protected void onDestroy() { if (pendingMic != null) pendingMic.deny(); web.destroy(); super.onDestroy(); }
}
