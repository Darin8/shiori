package app.shiori

import android.app.Application
import android.util.Log
import app.shiori.dict.DictionaryDownloads
import app.shiori.translate.ModelCleanup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Creates the [AppContainer] and runs the startup cleanup; nothing else. */
class ShioriApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // A download or import killed with the app leaves temp files in the cache; nothing is running yet.
        DictionaryDownloads.deleteStaleTempFiles(cacheDir)
        // Loads the translation settings and starts listening for changes, as before.
        container.translation
        // The on-device translation models are gone; free the space they took (once, off the main thread).
        container.scope.launch(Dispatchers.IO) {
            val freed = ModelCleanup.deleteDownloadedModels(noBackupFilesDir)
            if (freed > 0) Log.i("Shiori", "Deleted old translation models, freed ${freed / 1_000_000} MB")
        }
    }
}
