package com.example.moodle

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import android.Manifest // Manifest を import
import android.content.pm.PackageManager // PackageManager を import
import androidx.core.content.ContextCompat // ContextCompat を import
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import android.appwidget.AppWidgetManager // ← これを追加
import android.content.ComponentName    // ← これを追加
class MoodleUpdateWorker(appContext: Context, workerParams: WorkerParameters):
    CoroutineWorker(appContext, workerParams) {

    // ▼▼▼ 通知チャンネルIDなどを定義 ▼▼▼
    private val CHANNEL_ID = "MOODLE_ASSIGNMENT_REMINDER"
    private val NOTIFICATION_ID_PREFIX = 1000 // 通知IDのベース (課題ごとに変えるため)

    override suspend fun doWork(): Result {
        println("MoodleUpdateWorker: doWork() started.")
        val context = applicationContext
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val componentName = ComponentName(context, MoodleWidgetProvider::class.java)
        val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)

        if (appWidgetIds.isEmpty()) {
            println("MoodleUpdateWorker: No widgets found.")
            return Result.success()
        }

        // --- 課題取得 ---
        val (username, password) = CredentialsManager.loadCredentials(context)
        if (username.isNullOrBlank() || password.isNullOrBlank()) {
            println("MoodleUpdateWorker: Credentials not found.")
            return Result.failure() // 失敗として終了
        }

        try {
            val sesskey = MoodleApiService.loginAndGetSesskey(username, password)
            if (sesskey != null) {
                // ここでは余裕を持って30日分取得 (通知判定用)
                val events = MoodleApiService.fetchAssignmentsFromApi(sesskey, 30)
                println("MoodleUpdateWorker: Fetched ${events.size} assignments for notification check.")

                // ▼▼▼ 期限チェックと通知処理 ▼▼▼
                checkDueDatesAndNotify(events, context)

            } else {
                println("MoodleUpdateWorker: Login failed for notification check.")
                // ログイン失敗時は通知チェックもできない
            }
        } catch (e: Exception) {
            e.printStackTrace()
            println("MoodleUpdateWorker: Exception during notification check: ${e.message}")
            // 例外発生時もワーカー自体はリトライさせずに成功とする場合が多い
            // return Result.failure() // リトライさせたい場合
        }

        // --- ウィジェット更新通知 (これは変更なし) ---
        println("MoodleUpdateWorker: Found ${appWidgetIds.size} widgets. Triggering update.")
        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list_view)
        println("MoodleUpdateWorker: Update notification sent.")

        return Result.success()
    }

    // ▼▼▼ 期限チェックと通知を行う関数 ▼▼▼
    private fun checkDueDatesAndNotify(events: List<MoodleEvent>, context: Context) {
        val now = Instant.now()
        val twelveHoursLater = now.plus(12, ChronoUnit.HOURS)

        // 通知チャンネルを作成 (Android 8.0以降)
        createNotificationChannel(context)

        events.forEach { event ->
            val dueDate = Instant.ofEpochSecond(event.timesort ?: 0L)

            // 期限が現在時刻より後で、かつ12時間以内の場合
            if (dueDate.isAfter(now) && dueDate.isBefore(twelveHoursLater)) {
                println("MoodleUpdateWorker: Assignment due soon: ${event.name}")
                // 通知を表示
                showNotification(event, context)
            }
        }
    }

    // ▼▼▼ 通知チャンネルを作成する関数 ▼▼▼
    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "課題期限リマインダー"
            val descriptionText = "Moodle課題の期限が近づくと通知します"
            val importance = NotificationManager.IMPORTANCE_DEFAULT
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val notificationManager: NotificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
            println("MoodleUpdateWorker: Notification channel created.")
        }
    }

    // ▼▼▼ 通知を表示する関数 ▼▼▼
    private fun showNotification(event: MoodleEvent, context: Context) {
        // 通知をタップしたときにMainActivityを開くIntent
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            // 必要なら課題情報を渡す (今回はシンプルにアプリを開くだけ)
            // putExtra("EVENT_ID", event.id)
        }
        val pendingIntent: PendingIntent = PendingIntent.getActivity(context, event.id ?: 0, intent, PendingIntent.FLAG_IMMUTABLE)


        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground) // ★★★★★ 要修正: 適切なアイコンに ★★★★★
            .setContentTitle("課題期限接近: ${event.name}")
            .setContentText("期限まであと12時間以内です")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent) // タップ時の動作を設定
            .setAutoCancel(true) // タップしたら通知を消す

        // パーミッションチェック (Android 13以降)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                // パーミッションがない場合は通知を出せない
                println("MoodleUpdateWorker: POST_NOTIFICATIONS permission not granted.")
                // ★★★ 本来はここでユーザーに権限リクエストを促すなどの処理が必要だが、
                // Workerからは難しいため、MainActivity起動時などにリクエストするのが一般的 ★★★
                return
            }
        }


        // 通知IDを課題ごとにユニークにする (例: プレフィックス + イベントID)
        val notificationId = NOTIFICATION_ID_PREFIX + (event.id ?: event.hashCode())

        with(NotificationManagerCompat.from(context)) {
            notify(notificationId, builder.build())
            println("MoodleUpdateWorker: Notification shown for event ID: ${event.id}")
        }
    }
}