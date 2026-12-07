package com.jerryzwj.jianmusic

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MusicViewModel) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var showQueue by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }

    // 四个标签各留一份滚动位置；状态放在这一层，列表短暂离场（加载中/空态）也不会丢
    val rankState = rememberLazyListState()
    val searchState = rememberLazyListState()
    val favState = rememberLazyListState()
    val downState = rememberLazyListState()
    val listState = when (vm.tab) {
        Tab.RANK -> rankState
        Tab.SEARCH -> searchState
        Tab.FAV -> favState
        Tab.DOWN -> downState
    }

    // 换了搜索词才回到顶部，单纯切标签不动位置
    LaunchedEffect(vm.searchKeyword) {
        if (vm.searchKeyword.isNotBlank()) searchState.scrollToItem(0)
    }

    // 播放中细刷新，进度条走起来是滑的；暂停时放慢省电
    LaunchedEffect(Unit) {
        while (true) {
            vm.tick()
            delay(if (vm.isPlaying) 250 else 800)
        }
    }

    LaunchedEffect(vm.message) {
        vm.message?.let { text ->
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            vm.toastShown()
        }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Bg,
        bottomBar = {
            if (vm.queue.isNotEmpty()) {
                PlayerBar(vm, onOpenQueue = { showQueue = true })
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Header(
                dark = vm.dark,
                onAbout = { showAbout = true },
                onTheme = { vm.toggleDark() },
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .height(46.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    onSubmit = {
                        vm.search(query)
                        keyboard?.hide()
                    },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        vm.search(query)
                        keyboard?.hide()
                    },
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(78.dp),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = OnBrand),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text("搜索", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TabChip("热门", vm.tab == Tab.RANK) { vm.loadRanking() }
                // 搜索过的关键词留着，切到收藏/下载后还能点回来
                if (vm.searchKeyword.isNotBlank()) {
                    TabChip("搜索", vm.tab == Tab.SEARCH) { vm.showSearch() }
                }
                TabChip("收藏 ${vm.favorites.size}", vm.tab == Tab.FAV) { vm.loadFavorites() }
                TabChip("下载 ${vm.downloads.size}", vm.tab == Tab.DOWN) { vm.loadDownloads() }
            }

            Box(Modifier.weight(1f)) {
                when {
                    vm.loading && vm.songs.isEmpty() -> CenterHint(loading = true, text = "正在加载…")
                    vm.songs.isEmpty() -> CenterHint(loading = false, text = emptyText(vm))
                    else -> SongList(vm, listState)
                }
            }
        }
    }

        // 歌词铺满整屏，盖住列表和播放条
        if (vm.showLyrics) {
            LyricsScreen(vm, onClose = { vm.closeLyrics() }, onOpenQueue = { showQueue = true })
        }
    }

    if (showQueue) {
        QueueSheet(vm) { showQueue = false }
    }

    if (showAbout) {
        AboutSheet(vm) { showAbout = false }
    }

    vm.pickerSong?.let { song ->
        PartPickerSheet(vm, song)
    }
}

/** 多分 P 视频：挑一个 P 下，或者整包下 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PartPickerSheet(vm: MusicViewModel, song: Song) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val totalParts = vm.pickerParts.size.coerceAtLeast(song.parts)
    val doneCount = vm.pickerParts.count { vm.isPartDownloaded(song, it) }
    val progress = vm.downloadProgress[song.bvid]
    val busy = progress != null
    // 标题行常驻顶部，点一下快速收起 / 展开分 P
    var open by remember { mutableStateOf(true) }
    val chevron by animateFloatAsState(if (open) 90f else 0f, label = "partsChevron")

    ModalBottomSheet(
        onDismissRequest = { vm.closeParts() },
        sheetState = sheetState,
        containerColor = Surface1,
        dragHandle = { BottomSheetDefaults.DragHandle(color = LineColor) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 420f))
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
        ) {
            // 头部：封面 + 标题 + 出处，整行可点，折叠后也留在顶部
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { open = !open }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = song.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface2),
                )
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        song.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextMain,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        buildString {
                            append(song.bvid)
                            append(" · 共 $totalParts 个分 P")
                            if (doneCount > 0) append(" · 已下 $doneCount")
                        },
                        fontSize = 11.5.sp,
                        color = TextDim,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    painterResource(R.drawable.ic_next),
                    contentDescription = if (open) "收起分 P" else "展开分 P",
                    tint = TextDim,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(chevron),
                )
            }

            Spacer(Modifier.height(12.dp))

            if (vm.pickerLoading) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Surface2)
                        .padding(vertical = 18.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(color = Brand, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("正在读取分 P…", fontSize = 12.5.sp, color = TextDim)
                }
            } else {
                // 整包下载：一颗通栏胶囊，下载中显示百分比
                Surface(
                    onClick = { vm.downloadAllParts(song) },
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    color = if (busy) Surface2 else Brand,
                    border = if (busy) BorderStroke(1.dp, LineColor) else null,
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 13.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_download),
                            contentDescription = null,
                            tint = if (busy) TextDim else OnBrand,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            if (busy) "下载中 ${progress}%" else "全部下载（$totalParts）",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (busy) TextDim else OnBrand,
                        )
                    }
                }

                if (open) {
                    Spacer(Modifier.height(14.dp))

                    // 分 P 卡片：圆角容器 + 细分隔线，行内左侧圆形 P 角标
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Surface2,
                        border = BorderStroke(1.dp, LineColor),
                    ) {
                        LazyColumn(Modifier.heightIn(max = 392.dp)) {
                            itemsIndexed(vm.pickerParts) { index, part ->
                                val done = vm.isPartDownloaded(song, part)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !done) { vm.downloadPart(song, part) }
                                        .padding(start = 10.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(if (done) Brand.copy(alpha = 0.14f) else Surface1),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${part.page}",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (done) Brand else TextDim,
                                        )
                                    }
                                    Spacer(Modifier.width(11.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            part.part.ifBlank { "第 ${part.page} P" },
                                            fontSize = 13.sp,
                                            fontWeight = if (done) FontWeight.Normal else FontWeight.Medium,
                                            color = if (done) TextDim else TextMain,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "P${part.page} · ${fmtTime(part.duration.toLong())}",
                                            fontSize = 10.5.sp,
                                            color = TextDim,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(if (done) Brand.copy(alpha = 0.14f) else Surface1),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painterResource(if (done) R.drawable.ic_check else R.drawable.ic_download),
                                            contentDescription = if (done) "已下载" else "下载这一 P",
                                            tint = if (done) Brand else TextDim,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                                if (index != vm.pickerParts.lastIndex) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(start = 51.dp)
                                            .height(0.6.dp)
                                            .background(LineColor),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun emptyText(vm: MusicViewModel): String = when {
    vm.message != null -> vm.message!!
    vm.tab == Tab.FAV -> "还没有收藏，点歌单里的爱心试试"
    vm.tab == Tab.DOWN -> "还没有下载，点列表里的下载按钮试试"
    else -> "没有找到相关内容"
}

/* ------------------------------ 顶栏 ------------------------------ */

@Composable
private fun Header(dark: Boolean, onAbout: () -> Unit, onTheme: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Brand),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_note),
                contentDescription = null,
                tint = OnBrand,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text("简·音乐", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.weight(1f))
        // 太阳 / 月亮：一键换主题，不占多余位置
        IconButton(onClick = onTheme, modifier = Modifier.size(34.dp)) {
            Icon(
                painterResource(if (dark) R.drawable.ic_sun else R.drawable.ic_moon),
                contentDescription = if (dark) "切换到白天" else "切换到黑夜",
                tint = if (dark) TextDim else Brand,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            onClick = onAbout,
            shape = RoundedCornerShape(50),
            color = Surface2,
            border = BorderStroke(1.dp, LineColor),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("关于 / 更新", fontSize = 12.sp, color = TextMain)
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(R.drawable.ic_next), null, tint = TextDim, modifier = Modifier.size(12.dp))
            }
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(shape = RoundedCornerShape(50), color = Surface2, modifier = modifier.fillMaxHeight()) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_search),
                contentDescription = null,
                tint = TextDim,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text("搜索歌曲 / 歌手 / UP 主", color = TextDim, fontSize = 13.sp, maxLines = 1)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = TextMain, fontSize = 13.5.sp),
                    cursorBrush = SolidColor(Brand),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun TabChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) Brand.copy(alpha = 0.16f) else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) Brand.copy(alpha = 0.5f) else LineColor),
    ) {
        Text(
            text,
            color = if (selected) Brand else TextDim,
            fontSize = 12.5.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

/* ------------------------------ 列表 ------------------------------ */

@Composable
private fun SongList(vm: MusicViewModel, state: androidx.compose.foundation.lazy.LazyListState) {
    LazyColumn(
        state = state,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(key = "header") {
            Column(Modifier.padding(start = 6.dp, top = 4.dp, bottom = 8.dp)) {
                Text(vm.heading, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Spacer(Modifier.height(2.dp))
                Text(vm.subheading, fontSize = 12.sp, color = TextDim)
            }
        }
        itemsIndexed(vm.songs, key = { index, song -> "${song.bvid}-$index" }) { index, song ->
            SongRow(vm, index, song)
        }
        item(key = "bottom-space") { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun SongRow(vm: MusicViewModel, index: Int, song: Song) {
    val isCurrent = vm.currentTrack?.bvid == song.bvid &&
        (song.cid <= 0L || vm.currentTrack?.cid == song.cid)
    val parts = vm.expanded[song.bvid]
    val favorite = vm.isFavorite(song)

    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (isCurrent) Brand.copy(alpha = 0.12f) else Color.Transparent)
                .clickable { vm.onSongClick(song) }
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "%02d".format(index + 1),
                color = if (isCurrent) Brand else TextDim.copy(alpha = 0.7f),
                fontSize = 11.5.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(24.dp),
            )

            AsyncImage(
                model = song.cover,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Surface2),
            )

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        song.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 14.sp,
                        color = if (isCurrent) Brand else TextMain,
                        modifier = Modifier.weight(1f),
                    )
                    if (song.parts > 1) {
                        Spacer(Modifier.width(6.dp))
                        PartBadge(song.parts)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    subtitle(song),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 11.5.sp,
                    color = TextDim,
                )
            }

            Spacer(Modifier.width(8.dp))

            Text(fmtTime(song.duration.toLong()), fontSize = 11.5.sp, color = TextDim)

            if (vm.tab == Tab.DOWN) {
                IconButton(onClick = { vm.removeDownload(song) }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        contentDescription = "删除下载",
                        tint = TextDim,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else {
                val progress = vm.downloadProgress[song.bvid]
                val downloaded = vm.isDownloaded(song)
                when {
                    progress != null -> Text(
                        "${(progress * 100).toInt()}%",
                        fontSize = 10.5.sp,
                        color = Brand,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(38.dp),
                    )

                    else -> IconButton(
                        onClick = {
                            if (downloaded) {
                                vm.hint("已在本地，「下载」列表里可以删除")
                            } else {
                                vm.startDownload(song)
                            }
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            painterResource(if (downloaded) R.drawable.ic_check else R.drawable.ic_download),
                            contentDescription = "下载",
                            tint = if (downloaded) Brand else TextDim,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }

                IconButton(onClick = { vm.toggleFavorite(song) }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        painterResource(if (favorite) R.drawable.ic_heart_fill else R.drawable.ic_heart),
                        contentDescription = "收藏",
                        tint = if (favorite) Brand else TextDim,
                        modifier = Modifier.size(17.dp),
                    )
                }
                IconButton(
                    onClick = { vm.addToQueue(song.toTrack()) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_add),
                        contentDescription = "加入队列",
                        tint = TextDim,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }

        if (parts != null) {
            // 分 P 收进限高卡片：滚动只在卡片内部发生，歌曲行（总标题）始终留在原处
            var open by remember(song.bvid) { mutableStateOf(true) }
            val chevron by animateFloatAsState(if (open) 180f else 0f, label = "rowPartsChevron")

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Surface2,
                border = BorderStroke(1.dp, LineColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 6.dp),
            ) {
                Column(Modifier.animateContentSize(spring(dampingRatio = 0.82f, stiffness = 420f))) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { open = !open }
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "共 ${parts.size} 个分 P",
                            fontSize = 11.sp,
                            color = TextDim,
                            modifier = Modifier.weight(1f),
                        )
                        Text(if (open) "收起" else "展开", fontSize = 11.sp, color = Brand)
                        Spacer(Modifier.width(3.dp))
                        Icon(
                            painterResource(R.drawable.ic_chevron_down),
                            contentDescription = if (open) "收起分 P" else "展开分 P",
                            tint = Brand,
                            modifier = Modifier
                                .size(14.dp)
                                .rotate(chevron),
                        )
                    }

                    if (open) {
                        LazyColumn(Modifier.heightIn(max = 248.dp)) {
                            itemsIndexed(parts, key = { _, part -> "${song.bvid}-${part.cid}" }) { i, part ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { vm.onPartClick(song, part) }
                                        .padding(start = 10.dp, end = 11.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(Surface1),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${part.page}",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Brand,
                                        )
                                    }
                                    Spacer(Modifier.width(9.dp))
                                    Text(
                                        part.part.ifBlank { "第 ${part.page} P" },
                                        fontSize = 12.5.sp,
                                        color = TextMain,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        fmtTime(part.duration.toLong()),
                                        fontSize = 10.5.sp,
                                        color = TextDim,
                                    )
                                }
                                if (i != parts.lastIndex) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(start = 43.dp)
                                            .height(0.6.dp)
                                            .background(LineColor),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PartBadge(count: Int) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Brand.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, Brand.copy(alpha = 0.42f)),
    ) {
        Text(
            "${count}P",
            color = Brand,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

private fun subtitle(song: Song): String {
    if (song.subtitle.isNotBlank()) return song.subtitle
    val list = arrayListOf<String>()
    if (song.author.isNotBlank()) list.add(song.author)
    if (song.parts > 1) list.add("${song.parts} 个分 P")
    if (song.play > 0) list.add("${formatCount(song.play)} 播放")
    return list.joinToString(" · ")
}

private fun Song.toTrack(): Track = Track(bvid, cid, title, author, cover, duration)

private fun formatCount(value: Int): String = when {
    value >= 100_000_000 -> "%.1f亿".format(value / 100_000_000.0)
    value >= 10_000 -> "%.1f万".format(value / 10_000.0)
    else -> value.toString()
}

fun fmtTime(seconds: Long): String {
    if (seconds <= 0) return "0:00"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/* ------------------------------ 进度条 ------------------------------ */

/** 进度条 + 两端时间。拖拽状态收在这层，只有这里随手指重组 */
@Composable
private fun ProgressBlock(
    total: () -> Long,
    position: () -> Long,
    onSeek: (Float) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }

    val totalMs = total()
    val posMs = position()
    val liveFraction = if (totalMs > 0) (posMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
    val fraction = if (dragging) dragFraction else liveFraction

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            fmtTime((if (totalMs > 0) (fraction * totalMs).toLong() else posMs) / 1000),
            fontSize = 10.5.sp,
            color = if (dragging) Brand else TextDim,
            modifier = Modifier.width(40.dp),
        )
        FluidSlider(
            fraction = fraction,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 2.dp),
            onStart = {
                dragging = true
                dragFraction = it
            },
            onChange = { dragFraction = it },
            onFinish = {
                onSeek(dragFraction)
                dragging = false
            },
        )
        Text(
            fmtTime(totalMs / 1000),
            fontSize = 10.5.sp,
            color = TextDim,
            textAlign = TextAlign.End,
            modifier = Modifier.width(40.dp),
        )
    }
}

/** 自绘细轨进度条：跟手、不用 Material Slider 那一套内部动画 */
@Composable
private fun FluidSlider(
    fraction: Float,
    modifier: Modifier = Modifier,
    onStart: (Float) -> Unit,
    onChange: (Float) -> Unit,
    onFinish: () -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    val thumbR by animateFloatAsState(if (dragging) 8f else 6f, tween(130), label = "thumbR")
    val trackColor = LineColor
    val activeColor = Brand

    Canvas(
        modifier
            .fillMaxWidth()
            .height(30.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        val f = if (size.width > 0) (offset.x / size.width.toFloat()).coerceIn(0f, 1f) else 0f
                        onStart(f)
                        onChange(f)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val f = if (size.width > 0) (change.position.x / size.width.toFloat()).coerceIn(0f, 1f) else 0f
                        onChange(f)
                    },
                    onDragEnd = {
                        dragging = false
                        onFinish()
                    },
                    onDragCancel = {
                        dragging = false
                        onFinish()
                    },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val f = if (size.width > 0) (offset.x / size.width.toFloat()).coerceIn(0f, 1f) else 0f
                    onStart(f)
                    onChange(f)
                    onFinish()
                }
            },
    ) {
        val cy = size.height / 2f
        val r = thumbR.dp.toPx()
        val inset = r + 2.dp.toPx()
        val usable = (size.width - inset * 2f).coerceAtLeast(1f)
        val x = inset + usable * fraction.coerceIn(0f, 1f)
        val trackH = 4.dp.toPx()

        drawLine(trackColor, Offset(inset, cy), Offset(size.width - inset, cy), trackH, StrokeCap.Round)
        if (x > inset) {
            drawLine(activeColor, Offset(inset, cy), Offset(x, cy), trackH, StrokeCap.Round)
        }
        if (dragging) {
            drawCircle(activeColor.copy(alpha = 0.16f), r * 2.1f, Offset(x, cy))
        }
        drawCircle(activeColor, r, Offset(x, cy))
        drawCircle(Color.White.copy(alpha = 0.55f), r * 0.28f, Offset(x, cy))
    }
}

@Composable
private fun CenterHint(loading: Boolean, text: String) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(color = Brand, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
            Spacer(Modifier.height(12.dp))
        } else {
            Icon(
                painterResource(R.drawable.ic_note),
                contentDescription = null,
                tint = TextDim.copy(alpha = 0.4f),
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.height(10.dp))
        }
        Text(text, fontSize = 12.5.sp, color = TextDim)
    }
}

/* ------------------------------ 播放条 ------------------------------ */

@Composable
private fun PlayerBar(vm: MusicViewModel, onOpenQueue: () -> Unit) {
    val track = vm.currentTrack
    // 流体云式胶囊：默认展开，点标题行收成一条小胶囊
    var expanded by remember { mutableStateOf(true) }
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")

    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Surface1.copy(alpha = 0.97f),
            shape = RoundedCornerShape(26.dp),
            border = BorderStroke(1.dp, LineColor),
            shadowElevation = 12.dp,
        ) {
        Column(
            Modifier
                .fillMaxWidth()
                .animateContentSize(spring(dampingRatio = 0.78f, stiffness = 380f))
                .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 封面 + 标题整块点开歌词
                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { vm.openLyrics() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Disc(track?.cover.orEmpty(), vm.isPlaying)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            track?.title ?: "还没有开始播放",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextMain,
                        )
                        Text(
                            track?.author?.ifBlank { "哔哩哔哩" } ?: "从热门或搜索结果里挑一首",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 11.sp,
                            color = TextDim,
                        )
                    }
                }

                // 小箭头单独负责收起 / 展开，不再和标题抢点击
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable { expanded = !expanded },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_chevron_down),
                        contentDescription = if (expanded) "收起播放条" else "展开播放条",
                        tint = TextDim,
                        modifier = Modifier
                            .size(14.dp)
                            .rotate(chevron),
                    )
                }
                Spacer(Modifier.width(2.dp))

                IconButton(onClick = { vm.previous() }, modifier = Modifier.size(34.dp)) {
                    Icon(painterResource(R.drawable.ic_prev), "上一首", tint = TextDim, modifier = Modifier.size(18.dp))
                }
                PlayButton(vm)
                IconButton(onClick = { vm.next() }, modifier = Modifier.size(34.dp)) {
                    Icon(painterResource(R.drawable.ic_next), "下一首", tint = TextDim, modifier = Modifier.size(18.dp))
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column {
                    // 进度只在这个小组件里更新：拖拽时不会带着整条胶囊一起重组
                    ProgressBlock(
                        total = { if (vm.durationMs > 0) vm.durationMs else (track?.duration?.times(1000L) ?: 0L) },
                        position = { vm.positionMs },
                        onSeek = { vm.seekToFraction(it) },
                    )

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 2.dp, end = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { vm.cycleMode() }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                painterResource(
                                    when (vm.mode) {
                                        1 -> R.drawable.ic_repeat
                                        2 -> R.drawable.ic_shuffle
                                        else -> R.drawable.ic_repeat
                                    },
                                ),
                                "播放模式",
                                tint = if (vm.mode == 0) TextDim else Brand,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { vm.openLyrics() }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    painterResource(R.drawable.ic_lyric),
                                    "歌词",
                                    tint = if (vm.lyrics.isNotEmpty()) Brand else TextDim,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            // 数量直接排在图标右侧，不再压在图标上
                            IconButton(
                                onClick = onOpenQueue,
                                modifier = Modifier
                                    .height(34.dp)
                                    .widthIn(min = 36.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        painterResource(R.drawable.ic_queue),
                                        "播放队列",
                                        tint = TextDim,
                                        modifier = Modifier.size(19.dp),
                                    )
                                    if (vm.queue.isNotEmpty()) {
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            if (vm.queue.size > 999) "999+" else "${vm.queue.size}",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Brand,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
}

@Composable
private fun PlayButton(vm: MusicViewModel) {
    Box(
        Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(TextMain)
            .clickable { vm.togglePlay() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (vm.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
            contentDescription = "播放 / 暂停",
            tint = Bg,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun Disc(cover: String, spinning: Boolean) {
    val transition = rememberInfiniteTransition(label = "disc")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(20000, easing = LinearEasing), RepeatMode.Restart),
        label = "angle",
    )
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Surface2)
            .border(1.dp, LineColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (cover.isNotEmpty()) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .rotate(if (spinning) angle else 0f),
            )
        } else {
            Icon(painterResource(R.drawable.ic_note), null, tint = TextDim, modifier = Modifier.size(18.dp))
        }
    }
}

/* ------------------------------ 队列 ------------------------------ */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(vm: MusicViewModel, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        dragHandle = { BottomSheetDefaults.DragHandle(color = LineColor) },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("播放队列", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.width(6.dp))
            Text("${vm.queue.size}", fontSize = 12.sp, color = TextDim)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { vm.clearQueue() }) {
                Icon(painterResource(R.drawable.ic_delete), "清空", tint = TextDim, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDismiss) {
                Icon(painterResource(R.drawable.ic_close), "关闭", tint = TextDim, modifier = Modifier.size(18.dp))
            }
        }

        val queueState = rememberLazyListState(
            initialFirstVisibleItemIndex = (vm.currentIndex - 2).coerceAtLeast(0),
        )
        // 打开队列就落在正在播放那首上，不用自己翻
        LaunchedEffect(Unit) {
            if (vm.queue.isNotEmpty()) {
                queueState.scrollToItem((vm.currentIndex - 2).coerceIn(0, (vm.queue.size - 1).coerceAtLeast(0)))
            }
        }

        LazyColumn(
            state = queueState,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.height(420.dp),
        ) {
            itemsIndexed(vm.queue, key = { index, track -> "${track.key}-$index" }) { index, track ->
                val playing = index == vm.currentIndex
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (playing) Brand.copy(alpha = 0.13f) else Color.Transparent)
                        .then(
                            if (playing) Modifier.border(1.dp, Brand.copy(alpha = 0.42f), RoundedCornerShape(12.dp))
                            else Modifier
                        )
                        .clickable { vm.playAt(index) }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = track.cover,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Surface2),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            track.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp,
                            fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (playing) Brand else TextMain,
                        )
                        Text(
                            track.author,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 11.sp,
                            color = if (playing) Brand.copy(alpha = 0.7f) else TextDim,
                        )
                    }
                    if (playing) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Brand.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, Brand.copy(alpha = 0.4f)),
                        ) {
                            Text(
                                "播放中",
                                fontSize = 9.5.sp,
                                color = Brand,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                        Spacer(Modifier.width(2.dp))
                    }
                    IconButton(onClick = { vm.removeAt(index) }, modifier = Modifier.size(32.dp)) {
                        Icon(painterResource(R.drawable.ic_close), "移除", tint = TextDim, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
    }
}

/* ------------------------------ 歌词（全屏） ------------------------------ */

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LyricsScreen(vm: MusicViewModel, onClose: () -> Unit, onOpenQueue: () -> Unit) {
    BackHandler(onBack = onClose)

    val listState = rememberLazyListState()
    val lines = vm.lyrics
    val track = vm.currentTrack
    val total = if (vm.durationMs > 0) vm.durationMs else ((track?.duration ?: 0) * 1000L)
    val current = if (lines.isEmpty()) -1
    else lines.indexOfLast { it.timeMs <= vm.positionMs + 120 }.coerceAtLeast(0)
    val titleText = track?.let { LyricsApi.displayTitle(it.title, it.author) } ?: "还没有开始播放"
    var showManual by remember { mutableStateOf(false) }

    LaunchedEffect(track?.key) { vm.loadLyrics() }

    LaunchedEffect(current, lines.size) {
        if (current >= 0) listState.animateScrollToItem((current - 3).coerceAtLeast(0))
    }

    Surface(Modifier.fillMaxSize(), color = Bg) {
        Box(Modifier.fillMaxSize()) {
            // 封面当背景底纹，压得很淡
            if (track?.cover?.isNotBlank() == true) {
                AsyncImage(
                    model = track.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.16f),
                )
                Box(Modifier.fillMaxSize().background(Bg.copy(alpha = 0.82f)))
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // 顶栏
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 6.dp, end = 8.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable { onClose() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_back),
                            contentDescription = "返回",
                            tint = TextMain,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    // 歌名统一放在歌词区顶部的常驻标题里，这一行只留返回 / 刷新，避免标题重复叠在一起
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showManual = true }) {
                        Text("手动匹配", fontSize = 11.5.sp, color = TextDim)
                    }
                    IconButton(onClick = { vm.loadLyrics(force = true) }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            painterResource(R.drawable.ic_refresh),
                            "自动重新匹配",
                            tint = TextDim,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }

                // 歌词区
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    val hasLines = lines.isNotEmpty()

                    if (!hasLines && vm.lyricsLoading) {
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                titleText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextMain,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 28.dp),
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(track?.author.orEmpty(), fontSize = 11.5.sp, color = TextDim)
                            Spacer(Modifier.height(26.dp))
                            CircularProgressIndicator(color = Brand, strokeWidth = 2.5.dp, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("正在找歌词…", fontSize = 12.sp, color = TextDim)
                        }
                    } else if (!hasLines) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = 36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                titleText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextMain,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(track?.author.orEmpty(), fontSize = 11.5.sp, color = TextDim)
                            Spacer(Modifier.height(22.dp))
                            Icon(
                                painterResource(R.drawable.ic_lyric),
                                contentDescription = null,
                                tint = TextDim.copy(alpha = 0.45f),
                                modifier = Modifier.size(36.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                vm.lyricsError ?: "这首歌暂时没有歌词",
                                fontSize = 13.sp,
                                color = TextDim,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "可以点重新匹配再试一次，或换个版本 / 别的 UP 主的同名视频",
                                fontSize = 11.sp,
                                color = TextDim.copy(alpha = 0.7f),
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    onClick = { vm.loadLyrics(force = true) },
                                    shape = RoundedCornerShape(50),
                                    color = Brand.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, Brand.copy(alpha = 0.4f)),
                                ) {
                                    Text(
                                        "重新匹配",
                                        fontSize = 12.sp,
                                        color = Brand,
                                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Surface(
                                    onClick = { showManual = true },
                                    shape = RoundedCornerShape(50),
                                    color = Color.Transparent,
                                    border = BorderStroke(1.dp, LineColor),
                                ) {
                                    Text(
                                        "手动匹配",
                                        fontSize = 12.sp,
                                        color = TextMain,
                                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(top = 24.dp, bottom = 150.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            // 歌词头部：车机只镜像画面时也能看清是哪首歌
                            stickyHeader(key = "lyric_title") {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(Bg)
                                        .padding(horizontal = 30.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        titleText,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextMain,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        listOf(
                                            track?.author.orEmpty(),
                                            vm.lyricsMatch.takeIf { it.isNotBlank() }?.let { "词 $it" } ?: "词 未匹配",
                                        ).filter { it.isNotBlank() }.joinToString(" · "),
                                        fontSize = 11.5.sp,
                                        color = TextDim,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    Box(
                                        Modifier
                                            .size(width = 26.dp, height = 1.dp)
                                            .background(LineColor),
                                    )
                                    Spacer(Modifier.height(6.dp))
                                }
                            }
                            itemsIndexed(lines) { index, line ->
                                val active = index == current
                                Text(
                                    line.text,
                                    fontSize = if (active) 18.sp else 14.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) Brand else TextDim.copy(alpha = 0.85f),
                                    textAlign = TextAlign.Center,
                                    lineHeight = if (active) 28.sp else 22.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (total > 0) vm.seekToFraction(line.timeMs.toFloat() / total)
                                        }
                                        .padding(horizontal = 30.dp, vertical = 8.dp),
                                )
                            }
                        }
                        // 上下边缘淡出，避免歌词被硬切
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(30.dp)
                                .background(Brush.verticalGradient(listOf(Bg, Bg.copy(alpha = 0f)))),
                        )
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(36.dp)
                                .background(Brush.verticalGradient(listOf(Bg.copy(alpha = 0f), Bg))),
                        )
                    }
                }

                // 播放控件：进度 + 上一首 / 播放暂停 / 下一首
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, bottom = 6.dp),
                ) {
                    ProgressBlock(
                        total = { total },
                        position = { vm.positionMs },
                        onSeek = { vm.seekToFraction(it) },
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 歌曲列表
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { onOpenQueue() }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_queue),
                                "歌曲列表",
                                tint = TextDim,
                                modifier = Modifier.size(19.dp),
                            )
                            if (vm.queue.isNotEmpty()) {
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    if (vm.queue.size > 999) "999+" else "${vm.queue.size}",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Brand,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { vm.previous() }, modifier = Modifier.size(46.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_prev),
                                "上一首",
                                tint = TextDim,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.width(18.dp))
                        PlayButton(vm)
                        Spacer(Modifier.width(18.dp))
                        IconButton(onClick = { vm.next() }, modifier = Modifier.size(46.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_next),
                                "下一首",
                                tint = TextDim,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        // 播放模式，和左下的列表对称
                        IconButton(onClick = { vm.cycleMode() }, modifier = Modifier.size(46.dp)) {
                            Icon(
                                painterResource(
                                    when (vm.mode) {
                                        1 -> R.drawable.ic_repeat
                                        2 -> R.drawable.ic_shuffle
                                        else -> R.drawable.ic_repeat
                                    },
                                ),
                                "播放模式",
                                tint = if (vm.mode == 0) TextDim else Brand,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }
            }
        }

        if (showManual) {
            ManualLyricsDialog(
                vm = vm,
                defaultTitle = titleText,
                defaultArtist = track?.let { LyricsApi.displayArtist(it.title, it.author) } ?: "",
                onDismiss = { showManual = false },
            )
        }
    }
}
/* ------------------------------ 手动匹配歌词 ------------------------------ */

@Composable
private fun ManualLyricsDialog(
    vm: MusicViewModel,
    defaultTitle: String,
    defaultArtist: String,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf(defaultTitle) }
    var artist by remember { mutableStateOf(defaultArtist) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = Surface1,
            border = BorderStroke(1.dp, LineColor),
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(
                    "手动匹配歌词",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextMain,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "自动没匹配到、或者匹配错版本时，自己写歌名 / 歌手再搜一次，点结果就换上。",
                    fontSize = 11.5.sp,
                    color = TextDim,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(14.dp))

                LyricInputField(title, { title = it }, "歌名，例如 有何不可")
                Spacer(Modifier.height(8.dp))
                LyricInputField(artist, { artist = it }, "歌手，例如 许嵩（可留空）")
                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = { vm.searchLyricsManually(title, artist) },
                        shape = RoundedCornerShape(50),
                        color = Brand,
                    ) {
                        Text(
                            if (vm.manualLoading) "搜索中…" else "搜索",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OnBrand,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        onClick = {
                            vm.clearManualLyrics()
                            onDismiss()
                        },
                        shape = RoundedCornerShape(50),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, LineColor),
                    ) {
                        Text(
                            "关闭",
                            fontSize = 12.5.sp,
                            color = TextDim,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                when {
                    vm.manualLoading -> Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 22.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(color = Brand, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("正在搜…", fontSize = 11.5.sp, color = TextDim)
                    }

                    vm.manualSearched && vm.manualResults.isEmpty() -> Text(
                        "没搜到可用歌词，试试只写歌名，或换个写法（繁体 / 英文名）。",
                        fontSize = 11.5.sp,
                        color = TextDim,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )

                    else -> LazyColumn(Modifier.heightIn(max = 276.dp)) {
                        itemsIndexed(vm.manualResults) { index, c ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        vm.applyLyrics(c)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        c.title,
                                        fontSize = 13.sp,
                                        fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (index == 0) Brand else TextMain,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        listOf(
                                            c.artist.ifBlank { "未知歌手" },
                                            c.album.takeIf { it.isNotBlank() && it != "null" } ?: "",
                                            if (c.durationSec > 0) fmtTime(c.durationSec.toLong()) else "",
                                        ).filter { it.isNotBlank() }.joinToString(" · "),
                                        fontSize = 10.5.sp,
                                        color = TextDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    "用这条",
                                    fontSize = 11.sp,
                                    color = if (index == 0) Brand else TextDim.copy(alpha = 0.55f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricInputField(value: String, onChange: (String) -> Unit, hint: String) {
    Surface(shape = RoundedCornerShape(14.dp), color = Surface2, modifier = Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(hint, color = TextDim, fontSize = 12.5.sp, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = TextMain, fontSize = 13.sp),
                cursorBrush = SolidColor(Brand),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
/* ------------------------------ 关于 / 更新 ------------------------------ */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutSheet(vm: MusicViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        dragHandle = { BottomSheetDefaults.DragHandle(color = LineColor) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Brand),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_note),
                        contentDescription = null,
                        tint = OnBrand,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("简·音乐", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)
                    Text("版本 ${vm.appVersionName}（${vm.appVersionCode}）", fontSize = 12.sp, color = TextDim)
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                "音源来自哔哩哔哩，只取纯音频轨，不缓存视频；未登录状态最高 192K。仅供个人收听，请勿用于二次分发。",
                fontSize = 12.sp,
                color = TextDim,
                lineHeight = 18.sp,
            )

            Spacer(Modifier.height(16.dp))
            Text("应用更新", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(8.dp))

            when (val ui = vm.updateUi) {
                is UpdateUi.Idle -> {
                    Button(
                        onClick = { vm.checkUpdate() },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = OnBrand),
                    ) { Text("检查更新", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                }

                is UpdateUi.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = Brand, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("正在检查…", fontSize = 12.5.sp, color = TextDim)
                }

                is UpdateUi.Latest -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已是最新版本 ${ui.versionName}", fontSize = 12.5.sp, color = TextDim)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "再检查",
                        fontSize = 12.5.sp,
                        color = Brand,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { vm.checkUpdate() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                is UpdateUi.Found -> Column {
                    Text("发现新版本 ${ui.info.versionName}", fontSize = 13.sp, color = Brand, fontWeight = FontWeight.SemiBold)
                    if (ui.info.notes.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(ui.info.notes, fontSize = 12.sp, color = TextDim, lineHeight = 18.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Button(
                            onClick = { vm.downloadUpdate() },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = OnBrand),
                        ) { Text("立即更新", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { vm.dismissUpdate() }) {
                            Text("以后再说", fontSize = 13.sp, color = TextDim)
                        }
                    }
                }

                is UpdateUi.Downloading -> Column {
                    LinearProgressIndicator(
                        progress = ui.progress,
                        color = Brand,
                        trackColor = LineColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(50)),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "正在下载 ${(ui.progress * 100).toInt()}%（${toMb(ui.received)} / ${toMb(ui.total)}）",
                        fontSize = 12.sp,
                        color = TextDim,
                    )
                }

                is UpdateUi.Failed -> Column {
                    Text(ui.reason, fontSize = 12.5.sp, color = Color(0xFFE5484D))
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { vm.checkUpdate() },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Surface2, contentColor = TextMain),
                    ) { Text("重试", fontSize = 13.sp) }
                }
            }

            Spacer(Modifier.height(18.dp))
            Text("项目仓库", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(8.dp))
            Surface(
                onClick = { Updater.openUrl(context, Update.REPO_URL) },
                shape = RoundedCornerShape(10.dp),
                color = Surface2,
                border = BorderStroke(1.dp, LineColor),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("GitHub", fontSize = 12.5.sp, color = TextMain)
                        Text(Update.REPO_URL, fontSize = 11.sp, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(painterResource(R.drawable.ic_next), null, tint = TextDim, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

private fun toMb(bytes: Long): String = if (bytes <= 0) "—" else "%.1f MB".format(bytes / 1024.0 / 1024.0)