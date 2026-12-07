# 简·音乐（jian-music / web）

把哔哩哔哩当音源的本地音乐播放器：搜歌、听歌、排队、收藏，**只出声音不出画面**，不下载视频文件、不占硬盘。

零依赖，`node server.js` 就能跑，界面是原生 HTML/CSS/JS，没有构建步骤。

![播放中的主界面](shots/playing.png)

## 为什么需要一个本地服务

B 站的音频地址（`*.bilivideo.cn` 这类 CDN）带防盗链，浏览器里 `<audio src="…">` 直接引用会 403；而且搜索、取播放地址要带 Cookie 和 WBI 签名。所以整个链路是：

```
浏览器  ──/api/search──▶  本地 Node 服务  ──(WBI 签名 + Cookie)──▶  B 站 Web 接口
        ──/stream────▶  （补 Referer/UA 转发音频字节）──────▶  B 站 CDN
```

浏览器只跟 `127.0.0.1` 说话，签名、Cookie、Referer 全在服务端处理。

## 启动

需要 Node 18+（本机已装 Node 22）。

```bat
:: 方式一：双击
启动.bat

:: 方式二：命令行
cd D:\code\jian-music\web
node server.js
```

然后打开 <http://127.0.0.1:9123>。

端口被占用时，在 `config.json` 里改 `port`，或用 `set PORT=9200 && node server.js`。

## 功能

- **搜索**：顶部输入歌名 / 歌手 / UP 主；直接粘贴 `BV号` 或视频链接会跳过搜索直接播
- **热门**：哔哩哔哩音乐区排行榜（自动过滤 1 分钟以下的短片）
- **分 P 角标**：列表里带 `132P` 这类绿色角标的就是合集，副标题同时写明「132 个分 P」；单 P 视频不显示角标
- **多 P 视频**：点开带分 P 的合集会在行内展开分 P 列表，选一段就播；整张合集按 P 顺序入队，下一首自动是下一 P
- **播放队列**：点任意一条歌，整个当前列表进入队列；队列抽屉可跳播、移除、清空
- **收藏**：本机 localStorage 保存，换端口/刷新都还在
- **播放模式**：列表循环 / 单曲循环 / 随机
- **后台播放**：切到别的标签页声音不断；接了 MediaSession，系统媒体键、锁屏信息可用
- **快捷键**：`空格` 播放暂停，`←/→` 快退快进 5 秒，`↑/↓` 音量，`N` 下一首，`P` 上一首

![播放队列](shots/queue.png)

![搜索结果与分 P 角标](shots/search.png)

手机访问同一局域网地址即可用，界面已做窄屏适配：

![移动端](shots/mobile.png)

## 音质

| 登录状态 | 可用音质 |
|---|---|
| 未登录（默认） | 64K / 132K / **192K** |
| 填了 Cookie 且有大会员 | 增加 杜比全景声 / Hi-Res 无损 |

要更高音质，复制浏览器里 B 站的 Cookie 填到 `config.json` 的 `cookie` 字段，形如：

```json
{
  "port": 9123,
  "cookie": "SESSDATA=xxxx; bili_jct=xxxx; buvid3=xxxx"
}
```

Cookie 只存在本机这个文件里（已进 `.gitignore`），服务端不会外发。填完重启服务，播放栏右侧的音质标签会变成实际取到的档位。

## 接口

| 路径 | 说明 |
|---|---|
| `GET /api/search?kw=&page=` | 视频搜索（WBI 签名），返回 bvid / 标题 / UP / 封面 / 时长 |
| `GET /api/ranking?rid=3` | 音乐区排行榜 |
| `GET /api/detail?bvid=` | 视频详情 + 全部分 P |
| `GET /api/pages?bvid=` | 只取分 P 列表（列表补查角标用，比 detail 轻） |
| `GET /api/related?bvid=` | 相关推荐 |
| `GET /api/audio?bvid=&cid=&q=` | 解析 DASH 音频，返回本地 `/stream` 地址与实际音质 |
| `GET /stream?bvid=&cid=&q=` | 音频字节代理，支持 Range 拖动 |
| `GET /img?u=` | 封面图代理（仅放行 hdslb / biliimg / bilivideo 域名） |

`cid` 省略时自动取第一 P。

## 目录

```
web/
├─ server.js            Node 服务：WBI 签名、接口代理、音频流转发
├─ public/
│  ├─ index.html        页面骨架（图标用内联 SVG symbol）
│  ├─ style.css         深色主题样式
│  ├─ app.js            搜索、队列、播放器、收藏、快捷键
│  └─ favicon.svg       绿底圆角 + 白色音符图标
├─ shots/               README 用截图
├─ tools/screenshot.mjs 无头 Edge + CDP 截图脚本（改 UI 后用它更新截图）
├─ config.example.json  配置模板
└─ 启动.bat             双击启动
```

## 已知限制

- 只取音频流（DASH `audio`），视频轨完全不下发，所以「只放音乐」是真的只放音乐
- 解析出的音频直链有效期约 2 小时，服务端缓存 5 分钟自动刷新；长时间挂着播放不受影响
- 未登录时部分视频只有 64K 音轨（B 站本身如此），不是解析出错
- 搜索结果按 B 站默认排序返回，同一首歌常有多个搬运转载，播放量高的排前面

## 合规

音源来自哔哩哔哩公开接口，仅供个人学习和自用。请遵守 B 站用户协议，不要用于二次分发、批量抓取或商业用途。