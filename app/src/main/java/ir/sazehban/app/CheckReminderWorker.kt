package ir.sazehban.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CheckReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        return try {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "sazehban_check_due"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(NotificationChannel(channelId, "یادآوری سررسید چک", NotificationManager.IMPORTANCE_HIGH))
            }
            val prefs = applicationContext.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
            val checks = JSONArray(prefs.getString("ops_checks", "[]") ?: "[]")
            val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            formatter.isLenient = false
            val today = formatter.parse(formatter.format(Date()))?.time ?: System.currentTimeMillis()
            for (i in 0 until checks.length()) {
                val item = checks.getJSONObject(i)
                if (item.optBoolean("settled")) continue
                val due = runCatching { formatter.parse(item.optString("dueDate"))?.time }.getOrNull() ?: continue
                val days = (due - today) / 86400000L
                if (days in 0..3) {
                    val kind = item.optString("kind", "چک")
                    val number = item.optString("number")
                    val amount = item.optLong("amount")
                    val date = item.optString("dueDate")
                    val note = kind + " شماره " + number + " به مبلغ " + String.format(Locale.US, "%,d", amount) + " تومان؛ سررسید " + date
                    val notification = Notification.Builder(applicationContext, channelId)
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle("یادآوری چک سازه‌بان")
                        .setContentText(note)
                        .setStyle(Notification.BigTextStyle().bigText(note))
                        .setAutoCancel(true)
                        .build()
                    manager.notify(number.hashCode(), notification)
                }
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
