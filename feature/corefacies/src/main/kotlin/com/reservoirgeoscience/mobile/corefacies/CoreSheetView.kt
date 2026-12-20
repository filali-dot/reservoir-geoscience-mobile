package com.reservoirgeoscience.mobile.corefacies

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * The Core sheet drawn by the Windows software itself: its page is bundled as
 * an asset, the core is imported in it exactly as with its "Import" button,
 * and the SVG of its "Copy log (SVG)" button is shown (pinch to zoom).
 * Display only: beds are edited in the mobile log.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CoreSheetView(loadDocument: suspend () -> String, modifier: Modifier = Modifier) {
    var doc by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>("Drawing the core sheet…") }
    LaunchedEffect(Unit) {
        doc = runCatching { loadDocument() }.getOrElse { status = "Error: ${it.message}"; null }
    }
    Box(modifier.fillMaxSize()) {
        val d = doc
        if (d != null) AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    setBackgroundColor(android.graphics.Color.WHITE)
                    val bridge = Bridge(d) { msg -> post { status = msg } }
                    addJavascriptInterface(bridge, "RGMobile")
                    webViewClient = object : WebViewClient() {
                        private var injected = false
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        override fun onPageFinished(view: WebView, url: String) {
                            if (injected) return
                            injected = true
                            view.evaluateJavascript(SCRIPT, null)
                        }
                    }
                    loadUrl("file:///android_asset/windows/core-sheet-engine.html")
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        status?.let { s ->
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                if (s.startsWith("Error")) Text(s, color = MaterialTheme.colorScheme.error)
                else CircularProgressIndicator()
            }
        }
    }
}

private class Bridge(private val doc: String, private val onStatus: (String?) -> Unit) {
    @JavascriptInterface fun doc(): String = doc
    @JavascriptInterface fun done() = onStatus(null)
    @JavascriptInterface fun fail(msg: String) = onStatus("Error: $msg")
}

/**
 * Imports the core through the Windows "Import…" dialog, asks the Windows
 * "Copy log (SVG)" button for the sheet, takes the full text from its
 * Download button (the dialog shows only the first 300 000 characters), then
 * replaces the page with the SVG alone.
 */
private const val SCRIPT = """
(function(){
  try {
    var $ = function(id){ return document.getElementById(id); };
    var cap = null, OB = window.Blob;
    window.Blob = function(parts, opts){ try { cap = parts.join(''); } catch(e) {} return new OB(parts, opts); };
    URL.createObjectURL = function(){ return '#'; };
    URL.revokeObjectURL = function(){};
    var oc = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function(){};
    try { Object.defineProperty(navigator, 'clipboard', { value: { writeText: function(){ return Promise.resolve(); } }, configurable: true }); } catch(e) {}
    $('b-import').click();
    $('dlg-ta').value = RGMobile.doc();
    $('dlg-go').click();
    $('b-svg').click();
    $('dlg-dl').click();
    HTMLAnchorElement.prototype.click = oc;
    window.Blob = OB;
    var svg = cap || $('dlg-ta').value;
    if (!svg || svg.indexOf('<svg') < 0) { RGMobile.fail('the Windows engine returned no sheet'); return; }
    var m = /viewBox="0 0 ([0-9.]+) /.exec(svg), w = m ? Math.ceil(+m[1]) : 1600;
    document.open();
    document.write('<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=' + w + ', minimum-scale=0.05, maximum-scale=8, user-scalable=yes"></head><body style="margin:0;background:#fff">' + svg + '</body></html>');
    document.close();
    RGMobile.done();
  } catch(e) { RGMobile.fail(String(e && e.message || e)); }
})();
"""
