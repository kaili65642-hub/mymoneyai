package com.mymoneyai.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mymoneyai.app.data.AppDatabase
import com.mymoneyai.app.domain.FixedExpenseSchedule
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit

class DueReminderWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return Result.success()
        }

        return try {
            // Avoid calling suspend DAO methods inside the database use{} lambda.
            val db = AppDatabase.open(applicationContext)
            try {
                val financeDao = db.financeDao()
                val today = LocalDate.now()
                val month = YearMonth.from(today).toString()

                val rows = FixedExpenseSchedule.build(
                    financeDao.allActiveFixedExpenses(),
                    month
                )
                if (rows.isNotEmpty()) {
                    financeDao.insertFixedExpenseOccurrences(rows)
                }

                val until = today.plusDays(3).toString()
                val installments = financeDao.unpaidInstallmentsDueBy(until)
                val fixed = financeDao.unpaidFixedExpensesDueBy(until)

                val todayString = today.toString()
                val overdue = installments.count { it.dueDate < todayString } +
                    fixed.count { it.dueDate < todayString }
                val dueSoon = installments.size + fixed.size

                if (dueSoon > 0) {
                    createChannel()

                    val headline = if (overdue > 0) {
                        "有 $overdue 笔账单已逾期"
                    } else {
                        "未来 3 天有 $dueSoon 笔账单到期"
                    }

                    val detail = buildList {
                        installments.take(3).forEach {
                            add("分期第${it.installmentNumber}期 · ${it.dueDate} · RM ${"%.2f".format(it.amountMyr)}")
                        }
                        fixed.take(3).forEach {
                            add("${it.expenseName} · ${it.dueDate} · RM ${"%.2f".format(it.amountMyr)}")
                        }
                    }.joinToString("\n")

                    val notification = NotificationCompat.Builder(
                        applicationContext,
                        CHANNEL_ID
                    )
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle("My Money AI · $headline")
                        .setContentText(detail.ifBlank { "打开 App 查看账单" })
                        .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                        .setAutoCancel(true)
                        .build()

                    NotificationManagerCompat.from(applicationContext)
                        .notify(6205, notification)
                }
            } finally {
                db.close()
            }

            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(
                Context.NOTIFICATION_SERVICE
            ) as NotificationManager

            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "账单到期提醒",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "my_money_ai_due_reminders"

        fun schedule(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<DueReminderWorker>(24, TimeUnit.HOURS).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "my_money_ai_due_reminders",
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
