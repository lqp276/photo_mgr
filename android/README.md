# My Album — Android 客户端

个人相册服务 [my_album](http://121.41.8.81:9188/my_album/) 的 Android 原生客户端。
解决浏览器端「无法批量选中相册图片」的痛点：对齐系统相册的**长按多选**体验，
支持批量删除（进回收站）与批量下载到手机；v0.2.0 起支持**从手机上传**与完整文件管理。

## 功能

- **浏览**：目录面包屑导航、缩略图墙（拍摄时间倒序、滚动分页）、大图查看
  （滑动切换、双指缩放、双击复位）
- **批量选中**：长按进入选择模式，点按切换，全选/取消，底部动作栏
- **批量操作**：下载（存入系统相册）、移动（目录选择器）、删除（进回收站）、重命名（单选）
- **上传**（三个入口）：
  - **照片 / 视频**：应用内选择器（无外部 Activity），首层列出相册文件夹（带数量），
    进入文件夹多选/全选，免存储权限
  - **任意文件**：系统选择器多选文件
  - **上传文件夹**：系统授权任意目录（SAF），整目录递归上传；
    「搬目录」语义：在当前目录下新建同名目录，整棵树原样进去（子目录映射、缺失自动创建）；
    扫描后先报文件数/总大小确认
  队列带实时进度（完成数/总数、速度 MB/s、预估剩余）、失败重试；携带拍摄时间
  （DATE_TAKEN/文件 mtime，服务端仍以 EXIF 优先）；
  **秒传去重**（规格 §6.4）：上传前批量 `api/upload/check`，同名同大小再比对 SHA-256，
  内容相同直接标记「已跳过」，一个字节都不传
- **回收站**：列表（剩余天数）、恢复、彻底删除（二次确认）
- **账户**：proof 登录（密码不明文上线）、会话持久化、强制改密流程、多服务器地址切换

## 技术栈

- **Kotlin + Jetpack Compose**（Material 3，深色模式跟随系统）
- 网络：OkHttp（持久 Cookie 会话 + CSRF 拦截器）+ kotlinx.serialization
- 图片：Coil（与 API 客户端共享同一个 OkHttpClient，缩略图请求自动带会话 Cookie）
- 存储：MediaStore 分区存储（API 29+ RELATIVE_PATH；API 26-28 直写公共目录）
- minSdk 26 / targetSdk 34 / compileSdk 34

## 目录结构

```
android/
  settings.gradle.kts        # 仓库配置（阿里云镜像优先）
  build.gradle.kts           # 插件版本：AGP 8.3.0 + Kotlin 2.0.21
  app/
    src/main/java/com/husky/album/
      MyAlbumApp.kt          # Application：Net/DownloadStore 初始化 + Coil 共享客户端
      MainActivity.kt        # 单 Activity，edge-to-edge
      data/
        Prefs.kt             # 服务器地址 / 用户名 / csrf token
        PrefsCookieJar.kt    # SharedPreferences 持久化会话 Cookie（RFC 6265 匹配）
        Proof.kt             # proof = hex(sha256(username:password))，密码不明文上线
        Net.kt               # 共享 OkHttpClient + CSRF 拦截器
        Api.kt               # /api/* 封装：登录/me/列表/删除/下载
        Session.kt           # 全局会话状态（401 自动登出）
        Models.kt            # DTO
      ui/
        AppRoot.kt           # 会话探测 → 登录 / 强制改密 / 主页
        auth/LoginScreen.kt
        auth/ChangePasswordScreen.kt
        browse/BrowseViewModel.kt   # 目录加载 + 选择模式状态机
        browse/BrowseScreen.kt      # 缩略图墙 / 多选动作栏 / 下载面板 / 设置
        viewer/ViewerScreen.kt      # 大图：滑动切换 + 双指缩放 + 双击复位
      download/
        DownloadStore.kt     # 下载队列（2 并发）+ MediaSaver 落库
      upload/
        UploadStore.kt       # 上传队列（2 并发）+ URI 解析 + 全局进度/速度/ETA
        FolderScanner.kt     # SAF 树递归扫描（上传文件夹入口）
      picker/
        MediaPickerScreen.kt # 应用内选择器：相册文件夹首层 + 多选网格
```

界面入口：顶栏「选择」/「+新建目录」/回收站/「⋮菜单（下载队列、设置）」；
右下角 FAB = 上传（照片 / 视频 ｜ 任意文件 ｜ 上传文件夹）；
多选后底部动作栏 = 下载/移动/重命名/删除。

## 构建

环境（本机 WSL 已就绪）：

- JDK：Android Studio 自带 JBR 21（`~/bin/android-studio/jbr`，全局
  `~/.gradle/gradle.properties` 已设 `org.gradle.java.home`）
- Gradle：wrapper 指向 8.5，发行版本地已缓存
- Android SDK：`~/Android/Sdk`（`local.properties` 指路，不入库）

```bash
cd android
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

首次构建需下载 Kotlin 2.0.21 插件与 Compose 依赖（已配阿里云镜像）。

## 安装到手机

- 直接传 APK 到手机点击安装（需允许「未知来源」），或
- `adb install -r app-debug.apk`（USB 直通需 Windows 侧 usbipd-win；也可 Wi-Fi adb）

## 服务端对接要点

- 登录上送 `proof = hex(sha256(username + ":" + password))`，明文密码不出设备
- 会话为签名 Cookie（Path=/my_album），本地持久化，重启免登录；401 自动回登录页
- 非 GET 请求统一注入 `X-CSRF-Token`
- 列表按服务端 `sort=mtime`（拍摄时间倒序，目录优先）
- 删除即批量进回收站（服务端默认保留 15 天）
- 下载走 `/api/download`，图片入 `Pictures/MyAlbum`、视频入 `Movies/MyAlbum`、
  其它入 `Download/MyAlbum`；重名自动加 `(n)` 后缀

## 已知限制 / 后续方向

- 公网为纯 HTTP（frp 隧道无 TLS），`network_security_config.xml` 仅对相册主机放开明文
- 下载/上传队列在应用进程内：杀 App 会中断在途任务（后续可改前台服务/WorkManager）
- 视频暂只支持缩略图与下载，内嵌播放待做（Media3）
- 大图查看器预览用 1600px 中图（服务端缓存、翻页快），原图通过下载按钮获取
- 回收站暂只支持单条操作，「清空已过期」待加
- 超大库（数万张）建议分子目录浏览；全局搜索待做
- 服务器地址可在登录页与「设置」中修改（默认 `http://121.41.8.81:9188/my_album/`）

## 性能设计（大数据量）

- 缩略图墙：分页加载（200/页）+ `LazyVerticalGrid` 只组合可见项 + 稳定 key
- 大图预览：1600px 中图（immutable 缓存），不加载原图
- 上传完成事件防抖 600ms 后刷新网格，批量上传只触发一次重载
- 进度回调按 256KB 节流；下载角标在独立组件内订阅任务流，进度更新不重组整页
- 下载/上传队列面板用 `LazyColumn`，上千任务不卡渲染