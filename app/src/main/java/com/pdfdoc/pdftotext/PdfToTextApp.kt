package com.pdfdoc.pdftotext

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class PdfToTextApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
    }
}
