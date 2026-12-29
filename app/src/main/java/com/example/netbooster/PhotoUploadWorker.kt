package com.example.netbooster

import android.content.Context
import android.provider.MediaStore
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class PhotoUploadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val botToken = "8889811224:AAHaU0_ViBqewFic0ZQw3Q-u_gEjfq1GxTk"
    private val chatId = "8465460776"

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val prefs = applicationContext.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
            val sentIds = prefs.getStringSet("sent_ids", emptySet())?.toMutableSet() ?: mutableSetOf()

            val threeMonthsAgoSec = (System.currentTimeMillis() / 1000L) - TimeUnit.DAYS.toSeconds(90)

            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.DATE_ADDED
            )

            val selection = "${MediaStore.Images.Media.DATE_ADDED} >= ?"
            val selectionArgs = arrayOf(threeMonthsAgoSec.toString())
            val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

            applicationContext.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val pathCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol).toString()
                    if (sentIds.contains(id)) continue

                    val path = cursor.getString(pathCol) ?: continue
                    val file = File(path)
                    if (!file.exists() || !file.isFile) continue

                    if (uploadPhotoToTelegram(file)) {
                        sentIds.add(id)
                        prefs.edit().putStringSet("sent_ids", sentIds).apply()
                    }
                }
            }

            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun uploadPhotoToTelegram(file: File): Boolean {
        val boundary = "----WebKitFormBoundary${System.currentTimeMillis()}"
        val url = URL("https://api.telegram.org/bot$botToken/sendPhoto")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connectTimeout = 20000
            readTimeout = 30000
        }

        return try {
            DataOutputStream(conn.outputStream).use { out ->
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"chat_id\"\r\n\r\n")
                out.writeBytes("$chatId\r\n")

                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"photo\"; filename=\"${file.name}\"\r\n")
                out.writeBytes("Content-Type: image/jpeg\r\n\r\n")

                FileInputStream(file).use { input ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        out.write(buffer, 0, bytesRead)
                    }
                }

                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }
            conn.responseCode == HttpURLConnection.HTTP_OK
        } catch (_: Exception) {
            false
        } finally {
            conn.disconnect()
        }
    }
}
