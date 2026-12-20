package com.ajayrajesh.musify

import android.app.Application
import com.ajayrajesh.musify.data.MusifyDownloader
import com.ajayrajesh.musify.security.MusifyCrashLogStore
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

class MusifyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MusifyCrashLogStore.install(this)
        NewPipe.init(
            MusifyDownloader.instance,
            Localization("en", "IN"),
            ContentCountry("IN")
        )
    }
}
