# photo_mgr 项目状态（2026-12-11 交接快照）

## 服务器（只读分析为主，经用户授权有过两类改动：密码重置、上传去重）

- 连接：`ssh -p 2578 lqp@121.41.8.81`，代码 `~/code/my_album`，规格 `my_album-spec.md`（需求变更先改文档）
- 服务：Flask+waitress，`127.0.0.1:8190` 子路径 `/my_album/`；公网 `http://121.41.8.81:9188/my_album/`（frp，纯 HTTP）
- 启停：`scripts/start.sh / stop.sh / status.sh`（nohup+pidfile，非 systemd）；数据在 `~/album/<user>/`
- 已加服务端去重：`album/storage.py` `save_upload` 落位前 目录+同名+同大小+sha256 一致 → 丢弃临时文件返回 `state=skipped`（§6.4 已同步文档）；服务已重启加载
- 已加定期缩略图维护：`album/maintenance.py` 常驻线程启动时+每 7 天（`--thumb-sweep-days`/`ALBUM_THUMB_SWEEP_DAYS`，0 关闭）对账：清孤儿缓存+补生成缺失 w400；`scripts/prune_thumbs.sh` 改为同实现薄壳；规格 §6.3/§11 已同步；85 测试全绿
- 账号：root/alice 曾重置为 `Husky1`（用户已自行改密）；首登强制改密流程 web/app 均支持
- 重复副本已清理：`手机备份/相册/` 现仅 2 张原图

## Android 客户端（`~/lcode/photo_mgr/android`，包名 `com.husky.album`）

- 当前 **v0.2.11（versionCode 13）**，已装小米13（6e64ae9b）。v0.2.11：上传文件夹改「搬目录」语义（当前目录下新建同名目录整树进去，v0.2.10 是展开语义）；修根目录场景顶层 mkdir 被跳过的 404。v0.2.9：⋮ 菜单加「Upload queue」入口+在途角标（队列面板划走后可找回）。v0.2.8 起：v0.2.8：① 应用内选择器加文件夹（MediaStore bucket）首层视图；② 新「上传文件夹」入口：SAF OpenDocumentTree 授权任意目录 + `FolderScanner` 递归扫描 + 确认对话框 + 子目录映射（客户端先 `api/mkdir` 预建，单发通道对缺失目录返回 404）。v0.2.7：上传队列头部加 完成数/总数 + 实时速度(MB/s) + 预估剩余 + 进度条（`UploadStore.progress`：8s 滚动窗口速度采样 + 1Hz ticker）；另补了 MediaPickerScreen 漏加的 `@OptIn(ExperimentalMaterial3Api)`（该文件 17:20 才加、从未进过构建）
- 功能：目录浏览+缩略图墙+大图(1600中图) / 长按多选+全选 / 批量删除(回收站15天) / 批量下载(MediaStore Pictures|Movies/MyAlbum) / 上传(系统选择器, 免权限) / 上传秒传去重(check+本地sha256) / 回收站恢复+彻底删 / 移动+重命名+新建目录 / 设置(服务器地址+登出)
- 构建：`JAVA_HOME=~/bin/android-studio/jbr ./gradlew assembleDebug`（Gradle 8.5 缓存 dist、AGP 8.3.0、Kotlin 2.0.21、compose BOM 2024.10.01；依赖走阿里云镜像）
- 安装：`adb push … /data/local/tmp/ && adb shell pm install -r -g …`
- 界面入口：顶栏 [选择]+[⋮菜单(新建目录/回收站/下载队列/设置)]；右下 FAB 上传；多选底部动作栏
- 诊断：logcat tag `AlbumDiag`（生命周期/选择耗时/resolve 耗时）+ **主线程看门狗**（卡 >4s 自打主线程栈）

## 未决问题

1. ~~**选择器全选黑屏**~~ **已验证修复（2026-12-11 17:26 adb 真机复现）**：系统选择器「任意文件」入口 → 右上 ⋮ → 全选(174 项) → 选择，**不再黑屏**。
   证据：`AlbumDiag` 日志 `resolve 174 uris in 865ms`（IO 线程 17128，非主线程）、onStart/onResume 干净、看门狗 0 告警、MemAvailable 1.6GB、上传队列正常推进、缩略图墙刷新正常。
   复现自动化路径：documentsui ⋮ 菜单「全选」bounds 随目录变化，用 `uiautomator dump` 取坐标再 `input tap`；确认后 12s 连拍截图 + `dumpsys window mCurrentFocus` 验证。
   注：本次为 Camera 目录 174 张；全相册数千张走同一 IO resolve，线性扩展无主线程风险。
2. 上传队列无「全部取消」
3. 视频内嵌播放(Media3)、web 端 skipped 文案、回收站清空已过期、全局搜索、时间分组——均未做
4. 服务器库很小（root 14 文件）；用户手机相册很大（选择器全选=几千张）

## 环境坑（WSL/设备）

- 本 WSL 的 grep 带别名冲突：`grep -aE` 报 "conflicting matchers"，一律用 awk 过滤
- MIUI user build：`kill -3` 被拒、`/data/anr` 不可读 → 栈只能靠 app 自报（看门狗）
- 手机锁屏切断 USB 数据；USB 闪断后 usbipd 残留 stale export：`usbipd attach` 报 Device busy 时 `wsl --shutdown` 重启虚拟机再 attach
- 事发时手机曾内存耗尽（96MB 空闲+3GB swap）：黑屏也与系统级内存压力相关，复现前先清后台