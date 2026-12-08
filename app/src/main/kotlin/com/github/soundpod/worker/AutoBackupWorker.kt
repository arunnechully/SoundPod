package com.github.soundpod.worker

import android.content.Context
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.github.soundpod.backup.SoundPodBackupManager
import com.github.soundpod.utils.autoBackupUriPrefKey
import com.github.soundpod.utils.preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class AutoBackupWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val sharedPrefs = context.preferences
        val savedUriString = sharedPrefs.getString(autoBackupUriPrefKey, null) ?: return Result.failure()

        val treeUri = savedUriString.toUri()

        return try {
            val formatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)
            val dateString = LocalDateTime.now().format(formatter)
            val fileName = "SoundPod_Auto_$dateString.json"

            val pickedDir = DocumentFile.fromTreeUri(context, treeUri)
            val newFile = pickedDir?.createFile("application/json", fileName)
                ?: return Result.failure()

            withContext(Dispatchers.IO) {
                val stream = context.contentResolver.openOutputStream(newFile.uri)
                    ?: error("Could not open auto backup stream")
                stream.use { outputStream ->
                    SoundPodBackupManager.writeJsonBackup(outputStream)
                }
            }

            pickedDir.listFiles()
                .filter { it.name?.startsWith("SoundPod_Auto_") == true }
                .sortedByDescending { it.name }
                .drop(5)
                .forEach { oldFile ->
                    oldFile.delete()
                }

            Result.success()
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure()
        }
    }
}
