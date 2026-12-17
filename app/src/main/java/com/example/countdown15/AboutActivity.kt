package com.example.countdown15

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class AboutActivity : AppCompatActivity() {

    private lateinit var root: FrameLayout
    private var isDarkTheme = false
    private val isExporting = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT

        // 读取主题
        val prefs = getSharedPreferences("countdown15_prefs", Context.MODE_PRIVATE)
        isDarkTheme = prefs.getBoolean("dark_theme", false)

        setContentView(R.layout.activity_about)

        root = findViewById(R.id.aboutRoot)
        val content = findViewById<LinearLayout>(R.id.aboutContent)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            content.setPadding(
                content.paddingLeft,
                bars.top + dp(12f),
                content.paddingRight,
                bars.bottom + dp(32f)
            )
            insets
        }

        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isDarkTheme
        controller.isAppearanceLightNavigationBars = !isDarkTheme

        // 应用主题
        val bgColor = if (isDarkTheme) Color.parseColor("#000000") else Color.parseColor("#F7F7F7")
        val cardColor = if (isDarkTheme) Color.parseColor("#1C1C1E") else Color.parseColor("#FFFFFF")
        val dividerColor = if (isDarkTheme) Color.parseColor("#2C2C2E") else Color.parseColor("#ECECEC")
        val textColor = if (isDarkTheme) Color.parseColor("#FFFFFF") else Color.parseColor("#000000")
        val subTextColor = if (isDarkTheme) Color.parseColor("#8E8E93") else Color.parseColor("#999999")

        root.setBackgroundColor(bgColor)

        val aboutCard = findViewById<LinearLayout>(R.id.aboutCard)
        aboutCard.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16f).toFloat()
            setColor(cardColor)
        }
        aboutCard.clipToOutline = true

        findViewById<View>(R.id.divider1).setBackgroundColor(dividerColor)
        findViewById<View>(R.id.divider2).setBackgroundColor(dividerColor)

        findViewById<ImageView>(R.id.aboutBack).setColorFilter(textColor)
        findViewById<TextView>(R.id.aboutTitle).setTextColor(textColor)
        findViewById<TextView>(R.id.aboutAppName).setTextColor(textColor)
        findViewById<TextView>(R.id.aboutAppVersion).setTextColor(subTextColor)

        findViewById<TextView>(R.id.tvOpenSource).setTextColor(textColor)
        findViewById<TextView>(R.id.tvFeedback).setTextColor(textColor)
        findViewById<TextView>(R.id.tvExportLog).setTextColor(textColor)

        findViewById<TextView>(R.id.arrowOpenSource).setTextColor(subTextColor)
        findViewById<TextView>(R.id.arrowFeedback).setTextColor(subTextColor)
        findViewById<TextView>(R.id.arrowExportLog).setTextColor(subTextColor)

        findViewById<TextView>(R.id.aboutAppVersion).text = "v" + getAppVersion()

        // 返回
        findViewById<View>(R.id.aboutBack).setOnClickListener {
            finish()
        }

        // 开源代码
        findViewById<View>(R.id.itemOpenSource).setOnClickListener {
            openUrl("https://github.com/BylethCN/countdown15")
        }

        // 问题反馈
        findViewById<View>(R.id.itemFeedback).setOnClickListener {
            openUrl("https://github.com/BylethCN/countdown15/issues")
        }

        // 导出日志
        findViewById<View>(R.id.itemExportLog).setOnClickListener {
            exportLog()
        }
    }

    private fun openUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开链接", Toast.LENGTH_SHORT).show()
        }
    }

    /** 异步导出日志到系统下载目录（Android 9 及以下使用免权限应用目录） */
    private fun exportLog() {
        if (!isExporting.compareAndSet(false, true)) return

        Thread {
            val message = try {
                val log = collectAppLog()
                if (log.isBlank()) {
                    "无日志可导出"
                } else {
                    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val fileName = "countdown15_log_$timestamp.txt"

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        if (uri != null) {
                            contentResolver.openOutputStream(uri)?.use { os ->
                                os.write(log.toByteArray(Charsets.UTF_8))
                            }
                            "日志已导出到下载目录：$fileName"
                        } else {
                            "导出失败：无法创建文件"
                        }
                    } else {
                        // Android 9 及以下写入应用专属 Downloads 目录，无需额外存储权限
                        val downloads = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                        if (!downloads.exists()) downloads.mkdirs()
                        val file = File(downloads, fileName)
                        FileOutputStream(file).use { os ->
                            os.write(log.toByteArray(Charsets.UTF_8))
                        }
                        "日志已导出：${file.absolutePath}"
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                "导出失败：${e.message}"
            } finally {
                isExporting.set(false)
            }

            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** 收集 App 自己进程的日志 */
    private fun collectAppLog(): String {
        val sb = StringBuilder()
        var process: Process? = null
        try {
            process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time"))
            val myPid = android.os.Process.myPid().toString()
            process.inputStream.bufferedReader().use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    line?.let {
                        if (it.contains("($myPid)") || it.contains(" $myPid ")) {
                            sb.append(it).append('\n')
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            process?.destroy()
        }
        if (sb.isEmpty()) {
            sb.append("App: 倒计时15秒\n")
            sb.append("Version: ${getAppVersion()}\n")
            sb.append("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
            sb.append("Device: ${Build.MANUFACTURER} ${Build.MODEL}\n")
            sb.append("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
            sb.append("\n（未能抓取 logcat 日志，可能是系统权限限制）\n")
        }
        return sb.toString()
    }

    private fun getAppVersion(): String {
        return try {
            @Suppress("DEPRECATION")
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            pInfo.versionName ?: "0.0.1"
        } catch (e: Exception) {
            "0.0.1"
        }
    }

    private fun dp(value: Float): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
