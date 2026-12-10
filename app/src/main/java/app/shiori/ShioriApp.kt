package app.shiori

import android.app.Application
import android.util.Log
import app.shiori.dict.DictionaryDownloads
import app.shiori.translate.ModelCleanup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Creates the [AppContainer] and runs startup cleanup. */
class ShioriApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        DictionaryDownloads.deleteStaleTempFiles(cacheDir)
        container.scope.launch { container.knownWords.start() }
        container.scope.launch(Dispatchers.IO) {
            val freed = ModelCleanup.deleteDownloadedModels(noBackupFilesDir)
            if (freed > 0) Log.i(LOG_TAG, "Deleted old translation models, freed ${freed / 1_000_000} MB")
        }
    }
}
