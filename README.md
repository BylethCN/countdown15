# 倒计时15秒

一个简洁的 Android 倒计时小工具，界面参考小米时钟的计时页。设定时间、点开始、到点响铃，就这么简单。

## 功能

- 🕐 时/分/秒 滚轮选择，像行李箱密码锁一样滑动，支持循环与点击上下数字平滑步进
- ⏱ 圆环倒计时：大圆面 + 内缩轨道 + 蓝色剩余进度弧 + 弧末端圆点，基于单调时钟与屏幕刷新率逐帧渲染（不受系统动画缩放影响）
- ✨ 数字飞入飞出：开始时五段文字同步收拢进弹性舒展的圆环，停止时沿原路飞回，外围数字原地柔和淡入淡出
- ▶️ 一键开始，按下瞬间以「正中间的数字」为准（刚滑完立刻点也准确）
- 🔔 到点循环响铃并伴随柔和呼吸光环，支持按返回键停止响铃
- 📳 触感反馈，每滑过一格清脆机械震动
- 🎨 黑白双主题，右上角「更多」菜单里一键切换，自动记住并同步适配状态栏与手势导航条
- 📱 沉浸式全面屏，自动适配系统栏安全区与横竖屏状态恢复
- ⚙️ 关于页，圆角分组卡片，包含开源代码、问题反馈、后台异步导出日志

## 界面预览

| 设定时间（浅色） | 倒计时（浅色） | 倒计时（深色） | 关于页（深色） |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/picker_light.png" width="180" alt="设定时间（浅色）" /> | <img src="docs/screenshots/counting_light.png" width="180" alt="倒计时（浅色）" /> | <img src="docs/screenshots/counting_dark.png" width="180" alt="倒计时（深色）" /> | <img src="docs/screenshots/about_dark.png" width="180" alt="关于页（深色）" /> |

## 下载

从 [Releases](https://github.com/BylethCN/countdown15/releases) 页面下载最新的 `countdown15-vX.X.X.apk`，传到手机安装即可。

- 最低支持：Android 7.0（API 24）
- 目标版本：Android 14（API 34）

## 使用说明

1. 打开 App，滑动时/分/秒滚轮设定倒计时时长
2. 点下方 ▶ 开始倒计时
3. 倒计时中，点屏幕中间的数字可以重新开始
4. 倒计时结束，响铃并出现 ■ 停止按钮
5. 点 ■ 停止铃声，回到设定界面

右上角 ⋮ 更多菜单：

- 切换主题：黑 / 白之间切换
- 关于：查看开源代码、反馈问题、导出日志

## 开发

环境：

- Android Studio（或命令行 SDK）
- JDK 17 及以上
- Gradle **9.6.0**（仓库自带 wrapper，`./gradlew` 会自动下载；GitHub Actions 里用的是 8.7）
- Android Gradle Plugin 8.5.2
- Android SDK Platform 34、Build-Tools 34.0.0

构建命令：

```bash
./gradlew assembleDebug
```

或者直接推送到 `main` 分支，GitHub Actions 会自动构建并生成 APK。

产物：`app/build/outputs/apk/debug/app-debug.apk`；CI 会以 `versionName` 为 tag 创建 Release（如 `v0.0.115`）并附上 APK。

`local.properties` 里的 `sdk.dir` 指向本机 SDK 路径，不要提交（已在 `.gitignore` 中）。

### 签名

`debug` 构建使用 `fixedDebug` 配置，读取 `~/.android/debug.keystore`（密码均为 `android`）。GitHub Actions 通过 `secrets.DEBUG_KEYSTORE_BASE64` 还原同一份 keystore——本地和 CI 要保持同一个签名，否则打出来的 APK 无法互相覆盖安装。

### 目录结构

```
app/src/main/
├── java/com/example/countdown15/
│   ├── MainActivity.kt      主界面逻辑（状态机、主题、飞入/飞回、倒计时）
│   ├── RingTimerView.kt     圆环控件（圆盘、轨道、进度弧、圆点、阴影）
│   ├── WheelPicker.kt       自定义滚轮控件
│   └── AboutActivity.kt     关于页
├── res/
│   ├── layout/              界面布局
│   ├── drawable/            图标、按钮背景
│   ├── values/              颜色、主题、自定义属性
│   ├── font/                字体（Roboto Regular）
│   └── mipmap-*/            App 图标
└── AndroidManifest.xml
```

### 技术栈

- Kotlin
- 自定义 View：`WheelPicker`、`RingTimerView` 全部手写，不依赖第三方库
- 计时与动画：`SystemClock.elapsedRealtime()` + `postOnAnimation` 逐帧驱动圆环，`ViewPropertyAnimator` + `ValueAnimator` 协同实现飞入/飞回与外围数字淡入淡出
- GitHub Actions：自动构建、签名、发布

## 开源协议

本项目采用 [MIT License](LICENSE)，可自由使用、修改、分发。

## 致谢

- 字体：[Roboto Regular](https://fonts.google.com/specimen/Roboto)（Apache License 2.0）
- 图标生成：[IconKitchen](https://icon.kitchen)
- 界面参考：小米时钟
