package com.ronimus.marquee.ui

import android.content.Context
import android.content.pm.PackageManager
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Printing reports through Android's print system (tablets and phones; Android TV, including the
 * Shield, has no print service, so the buttons don't appear there).
 */
object Printing {
    fun available(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PRINTING) &&
            context.getSystemService(Context.PRINT_SERVICE) != null

    // Kept until the print dialog has the document; a WebView that's garbage-collected mid-print cancels it.
    private var pending: WebView? = null

    /** Opens the system print dialog for a plain-text report, laid out as a monospaced page. */
    fun printText(context: Context, title: String, text: String) {
        val html = buildString {
            append("<html><head><meta charset='utf-8'><style>")
            append("body{font-family:sans-serif;margin:24px}h1{font-size:18px;margin:0 0 4px}")
            append(".when{color:#666;font-size:11px;margin-bottom:14px}")
            append("pre{font-family:monospace;font-size:10.5px;white-space:pre-wrap;line-height:1.35}")
            append("</style></head><body>")
            append("<h1>").append(escape(title)).append("</h1>")
            append("<div class='when'>Marquee · ")
            append(escape(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.LONG, java.text.DateFormat.SHORT).format(java.util.Date())))
            append("</div><pre>").append(escape(text)).append("</pre></body></html>")
        }
        val web = WebView(context)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
                val job = "Marquee - $title"
                pm.print(job, view.createPrintDocumentAdapter(job), PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.NA_LETTER).build())
                pending = null
            }
        }
        pending = web
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
