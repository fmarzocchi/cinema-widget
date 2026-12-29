package it.fmarzocchi.cinemaroma

import android.app.Application
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import coil.ImageLoader
import coil.ImageLoaderFactory
import java.util.concurrent.TimeUnit

class CinemaApp : Application(), ImageLoaderFactory {
    // Senza questo, se Android segnala per errore "offline" le locandine non vengono nemmeno richieste.
    override fun newImageLoader() = ImageLoader.Builder(this).networkObserverEnabled(false).build()
}

/** Tiene aggiornato il widget: ogni mezz'ora toglie gli orari passati, ogni ora riscarica i dati. */
class Aggiornatore(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (inputData.getBoolean("subito", false) || Archivio.eta(c) > UN_ORA) runCatching { Archivio.aggiorna(c) }
        CinemaWidget.disegna(c)
        return Result.success()
    }

    companion object {
        private const val UN_ORA = 55 * 60 * 1000L

        fun programma(c: Context) {
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(
                "periodico", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<Aggiornatore>(30, TimeUnit.MINUTES).build(),
            )
        }

        fun ferma(c: Context) {
            WorkManager.getInstance(c).cancelUniqueWork("periodico")
        }

        /** subito = scarica anche se i dati sono recenti (pulsante Aggiorna). */
        fun ora(c: Context, subito: Boolean) {
            WorkManager.getInstance(c).enqueueUniqueWork(
                "ora", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<Aggiornatore>()
                    .setInputData(workDataOf("subito" to subito))
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build(),
            )
        }
    }
}
