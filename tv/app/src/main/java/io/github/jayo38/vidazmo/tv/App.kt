package io.github.jayo38.vidazmo.tv

import android.app.Application
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.allowRgb565

const val TAG = "VidazmoTV"

class App : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Servidor.empezar(this)
        Log.i(TAG, "arranca, ligero=${Equipo.ligero(this)}")
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val ligero = Equipo.ligero(this)
        return ImageLoader.Builder(context)
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, if (ligero) 0.12 else 0.2).build() }
            .allowRgb565(ligero)
            .build()
    }
}
