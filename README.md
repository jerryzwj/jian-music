# 简·音乐

把哔哩哔哩当音源的「只放音乐」播放器。只取视频里的纯音频轨，不缓存视频画面。

两个端共用一套思路，但实现不同：

| | 网页版 (`web/`) | 安卓版 (`android/`) |
| --- | --- | --- |
| 音源获取 | 本地 Node 服务补 `Referer` / `UA` 后转发字节 | ExoPlayer 自定义 DataSource 直接加请求头 |
| 搜索 / 播放地址 | 服务端做 WBI 签名 | App 内做 WBI 签名 |
| 分 P | `/api/pages` 补查，列表显示 `132P` 角标 | 点行展开分 P 胶囊，选 P 整张合集入队 |
| 音质 | 未登录最高 192K（30280） | 同 |
| 后台播放 | 浏览器标签页 | Media3 `MediaSessionService` + 通知栏 / 锁屏 / 蓝牙键 |
| 更新 | — | 应用内检查更新 → 下载 APK → 拉起系统安装器 |

## 网页版

```bash
cd web
node server.js          # 默认 http://127.0.0.1:9123
```

Windows 下直接双击 `web/启动.bat`。端口、Cookie 在 `web/config.json`（参考 `config.example.json`）。

![播放中](web/shots/playing.png)

![搜索与分 P 角标](web/shots/search.png)

## 安卓版

- 包名 `com.jerryzwj.jianmusic`，minSdk 26 / targetSdk 34，Kotlin + Compose + Media3。
- 直接装 Release 包即可，无需本地服务。
- 榜单 / 搜索 / 收藏 / 下载四个列表，搜索过的关键词会留一个「搜索」标签，切走之后点回来还是原结果。
- 支持分 P：列表里展开成圆角卡片，卡内独立滚动，歌曲行（总标题）始终留在屏幕上，点「收起 / 展开」快速折叠；下载时按整包把每个 P 都存成本地音轨。
- 离线播放：下载落到 App 私有目录，播放时优先读本地文件，断网也能听。
- 配色两套：默认夜间深色，右上角太阳 / 月亮图标一键切到白天亮色，状态栏图标跟着变。
- 播放队列：点队列按钮直接滚到正在播放那首并高亮标「播放中」。
- 进度条自绘：细轨 + 弹性圆钮，拖拽跟手，支持点哪跳哪。
- 搜索限定音乐区（`tids=3`），不再混进盘点、采访、合集那类视频；榜单同样是音乐区。
- 歌词：自动按「歌名 + 歌手」去 [lrc.cx](https://api.lrc.cx) 匹配，逐行时间戳同步高亮，当前句自动滚到视线位置。
- 点播放条上的封面或标题直接进全屏歌词页；歌词区顶部是常驻标题（干净歌名 + UP 主 + 歌词来源），滚动不消失，映射到车机也能一眼看出是哪首。
- 歌词页底部是完整播放控件（进度、上一首 / 播放暂停 / 下一首、播放模式），左下角就是歌曲列表，点开换歌、歌词自动重新匹配；点任意一句歌词跳到那句。
- 换歌会立刻清空上一首歌词并显示「正在匹配歌词…」，不会串词；没匹配到会提示换版本或点重新匹配。
- 更新检查自带抗抖动：每条镜像最多试 3 次（0.6s / 2s 退避），超时放宽到 20 秒；下载 APK 每条镜像也重试一次再换源。
- 手动匹配：自动匹配不到或匹配错版本时，点顶栏「手动匹配」自己填歌名 / 歌手搜一次，列表里挑一条用上（歌手默认预填从标题拆出来的那位，不会拿 UP 主充数）。
- 接口说明：文档里的 `/api/v1/lyrics/single` 已 404，实际用 `/jsonapi`（带匹配分的多候选 JSON）挑最优，再退回 `/lyrics`（纯 LRC）。

从 [Releases](https://github.com/jerryzwj/jian-music/releases) 下载最新 APK（当前 v1.0.9），或者装好之后在 App 内「关于 / 更新」里点检查更新。

![首页与榜单](android/shots/home.png)

![搜索限定音乐区](android/shots/search_music_only.png)

![列表内展开分 P](android/shots/parts_151_open.png)

![播放队列定位到正在播放](android/shots/queue_reopen.png)

![全屏歌词与播放控件](android/shots/lyrics_full.png)

![歌词页常驻标题](android/shots/lyrics_title.png)

![手动匹配歌词](android/shots/lyrics_manual2.png)

![歌词页直接换歌](android/shots/lyrics_queue.png)

![本地下载与离线播放](android/shots/down_list.png)

![白天模式](android/shots/light.png)

编译：

```bash
set JAVA_HOME=C:\Program Files\Java\jdk-17
gradle -p android assembleRelease
```

产物在 `android/app/build/outputs/apk/release/`。

![关于与更新](android/shots/update.png)

## 应用内更新怎么工作

1. App 拉根目录 `version.json`（依次试 ghfast、gh-proxy、`releases/latest/download`、jsDelivr、raw、gitmirror，每条 8 秒超时）。
2. `versionCode` 比本机大就提示更新，展示 `notes`。
3. 点更新后按 `apkUrl` → `apkUrlMirror` → `mirrors[]` 逐个下载到 cache，校验 `size` 和 `md5`。
4. 用 FileProvider 拉起系统安装器（首次需要允许「安装未知来源应用」）。

发新版流程：改 `app/build.gradle.kts` 里的 `versionCode` / `versionName` → 编译 → 建 Release 上传 APK → 更新根目录 `version.json` 的四个字段（`versionCode` / `versionName` / `size` / `md5`）与下载地址。

## 说明

音源来自哔哩哔哩，仅供个人收听，请勿用于二次分发或商业用途。未登录状态最高 192K，带上自己账号的 Cookie（网页版 `config.json`）可以解锁更高音质，具体以账号权限为准。