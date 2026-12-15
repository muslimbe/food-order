package uz.jarvis.app

import android.app.Application

class JarvisApp : Application() {
    lateinit var voice: VoiceController
        private set

    override fun onCreate() {
        super.onCreate()
        voice = VoiceController(this)
    }
}

val android.content.Context.jarvis: VoiceController
    get() = (applicationContext as JarvisApp).voice
