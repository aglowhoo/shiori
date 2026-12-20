package app.shiori.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shiori.model.Bookmark
import app.shiori.model.Folder
import app.shiori.model.Place
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 栞の指すもの。ブックマークやフォルダを落とす先にもなる */
sealed interface DropTarget {
    /** いちばん外側。フォルダを外に出すときだけ落とせる */
    data object Root : DropTarget
    data object Unsorted : DropTarget
    data class Into(val folderId: String) : DropTarget
    data object NewFolder : DropTarget
}

/** ドラッグ中の指の位置と、その下にある栞を追いかける */
@Stable
class DragState(private val tapSlop: Float) {
    var ids by mutableStateOf<Set<String>>(emptySet())
        private set
    var cover by mutableStateOf<Bookmark?>(null)
        private set
    /** 栞そのものを運んでいるときの、そのフォルダ */
    var folder by mutableStateOf<Folder?>(null)
        private set
    var pointer by mutableStateOf(Offset.Zero)
        private set
    /** 持ち上げてから指を動かしたか。動かすまでは、指の下に栞があっても落とす先とみなさない */
    var hasMoved by mutableStateOf(false)
        private set
    private var start = Offset.Zero
    private var accepts: (DropTarget) -> Boolean = { true }
    private val slips = mutableStateMapOf<DropTarget, Rect>()

    /** 棚の階層が変わってから指を動かすまでは、開いたフォルダを指しているとみなす。指の下に来た別の栞には入れない */
    private var landing by mutableStateOf<Landing?>(null)
    private var isSwitching = false

    /** 運んでいる途中で開いたフォルダ。栞のない余白で離しても、ここに入る */
    private var openedFolder by mutableStateOf<DropTarget?>(null)

    private class Landing(val target: DropTarget?, val at: Offset)

    val isDragging: Boolean get() = ids.isNotEmpty() || folder != null
    val isLanding: Boolean get() = landing != null

    /** 指の下の栞。落とせないものも含む。棚より下にはみ出しても外れないよう、横の位置だけで決める */
    val under: DropTarget? by derivedStateOf {
        val landing = landing
        when {
            !isDragging || !hasMoved -> null
            landing != null -> landing.target
            else -> slipAt(pointer, reach = 24f)
        }
    }

    /** 今離したら入る先 */
    val hovered: DropTarget? by derivedStateOf {
        (under ?: openedFolder.takeIf { isOverShelf })?.takeIf { accepts(it) }
    }

    val hoveredTop: Float? get() = hovered?.let { slips[it]?.top }

    val isOverShelf: Boolean
        get() = isDragging && !isLanding && slips.isNotEmpty() && pointer.y >= slips.values.minOf { it.top } - 24f

    fun slipAt(at: Offset, reach: Float = 0f): DropTarget? =
        slips.entries.firstOrNull { (_, r) -> at.x in r.left..r.right && at.y >= r.top - reach }?.key

    fun start(ids: Set<String>, cover: Bookmark, at: Offset) {
        begin(at) { it != DropTarget.Root }
        this.cover = cover
        this.ids = ids
    }

    fun start(folder: Folder, at: Offset, accepts: (DropTarget) -> Boolean) {
        begin(at, accepts)
        this.folder = folder
    }

    private fun begin(at: Offset, accepts: (DropTarget) -> Boolean) {
        this.accepts = accepts
        start = at
        pointer = at
        hasMoved = false
        landing = null
        openedFolder = null
        isSwitching = false
    }

    fun moveTo(at: Offset) {
        pointer = at
        if ((at - start).getDistance() >= tapSlop) hasMoved = true
        val landed = landing ?: return
        if (!isSwitching && (at - landed.at).getDistance() >= tapSlop * 2) landing = null
    }

    /** 運んでいる途中で、棚が [folderId] の中に切り替わる */
    fun switchLevel(folderId: String?) {
        isSwitching = true
        openedFolder = folderId?.let(DropTarget::Into)
        landing = Landing(openedFolder, pointer)
    }

    fun levelReady() {
        isSwitching = false
    }

    fun stop() {
        ids = emptySet()
        cover = null
        folder = null
        hasMoved = false
        landing = null
        openedFolder = null
    }

    fun place(target: DropTarget, bounds: Rect) {
        slips[target] = bounds
    }

    fun remove(target: DropTarget) {
        slips.remove(target)
    }
}

val ShelfHeight = 64.dp

/** ドラッグや選択の途中で、一覧はそのままに棚だけ開いている階層 */
private class OpenLevel(val folderId: String?)

/**
 * 画面下の棚。ページの間から栞が覗いている。
 * 普段は場所の切り替えに使い、ドラッグ中や選択中は栞がせり上がって移動先になる。
 * 中にフォルダのある栞を選ぶと棚の中身が入れ替わり、その栞を左端に残して中のフォルダが並ぶ。
 * @param onLevel 棚に出ている階層が変わったとき
 */
@Composable
fun Shelf(
    state: HomeState,
    drag: DragState,
    greeting: Boolean,
    onGreeted: () -> Unit,
    onGo: (Place) -> Unit,
    onMoveSelected: (Folder?) -> Unit,
    onNewFolder: (level: String?) -> Unit,
    onDrop: () -> Unit,
    onLevel: (level: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val tree = state.tree
    var width by remember { mutableStateOf(0) }
    val selecting = state.browse.selected.isNotEmpty()
    val raised = drag.isDragging || selecting
    val place = state.browse.place

    var opened by remember { mutableStateOf<OpenLevel?>(null) }
    LaunchedEffect(raised) { if (!raised) opened = null }
    val override = opened.takeIf { raised }
    val level = if (override != null) override.folderId else state.placeLevel

    fun open(folderId: String?) {
        if (raised) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            opened = OpenLevel(folderId)
            if (drag.isDragging) drag.switchLevel(folderId)
        } else {
            onGo(folderId?.let { Place.InFolder(it) } ?: Place.All)
        }
    }

    // 起動したときは、左の栞から順に顔を出す。何枚あっても1秒以内に終わるよう、途中からは同時に出す
    var risen by remember { mutableStateOf(if (greeting) 0 else Int.MAX_VALUE) }
    LaunchedEffect(state.isReady) {
        if (!state.isReady || risen == Int.MAX_VALUE) return@LaunchedEffect
        repeat(GREETING_SLIPS) {
            risen++
            delay(60)
        }
        risen = Int.MAX_VALUE
        onGreeted()
    }

    // 階層が変わったら、今の栞を引っ込めてから、次の階層の栞を左から順に出す
    var shown by remember { mutableStateOf(level) }
    var entered by remember { mutableStateOf(Int.MAX_VALUE) }
    var pulled by remember { mutableStateOf<DropTarget?>(null) }
    val pull = remember { Animatable(0f) }
    LaunchedEffect(shown) { onLevel(shown) }
    LaunchedEffect(level) {
        if (shown != level) {
            entered = 0
            delay(SINK_MILLIS.toLong())
            shown = level
            pulled = null
            drag.levelReady()
            // 指が棚に触れていると、位置を戻す処理は取り消される。それで栞が引っ込んだままにならないよう、別に動かす
            scope.launch { pull.snapTo(0f) }
            scope.launch { scroll.scrollTo(0) }
            repeat(GREETING_SLIPS) {
                entered++
                delay(35)
            }
        }
        drag.levelReady()
        entered = Int.MAX_VALUE
    }

    // 運んだまま待つと、その栞の中が開く。左端の親の上で待つと、1つ外側に戻る
    fun canOpen(target: DropTarget?) = target is DropTarget.Into &&
        (target.folderId == shown || (tree.hasChildren(target.folderId) && target.folderId != drag.folder?.id))
    fun openOrLeave(target: DropTarget?) {
        val id = (target as? DropTarget.Into)?.folderId ?: return
        open(if (id == shown) tree.find(id)?.parentId else id)
    }
    val waiting = drag.under.takeIf { !drag.isLanding && canOpen(it) }
    LaunchedEffect(waiting) {
        if (waiting == null) return@LaunchedEffect
        delay(OPEN_MILLIS.toLong())
        openOrLeave(waiting)
    }

    // 栞を持ったまま端に寄せると、棚が横に流れる
    LaunchedEffect(drag.isDragging) {
        val edge = with(density) { 56.dp.toPx() }
        while (drag.isDragging) {
            withFrameNanos { }
            if (!drag.isOverShelf) continue
            val x = drag.pointer.x
            if (x < edge) scroll.scrollBy(-14f) else if (x > width - edge) scroll.scrollBy(14f)
        }
    }

    // 下に押し込んで戻れるのは、今いる栞だけ。棚だけ開いているときは、左端の親がそれにあたる
    val current = when {
        raised -> shown?.let(DropTarget::Into)
        place is Place.InFolder -> DropTarget.Into(place.folderId)
        place == Place.Unsorted -> DropTarget.Unsorted
        else -> null
    }
    val gestures by rememberUpdatedState(object : SlipGestures {
        override fun onPull(target: DropTarget, distance: Float) {
            pulled = target
            // 戻れない栞は、少しだけ沈んで止まる
            val shift = if (target == current) distance else (distance * 0.2f).coerceAtMost(with(density) { 10.dp.toPx() })
            scope.launch { pull.snapTo(shift) }
        }

        override fun onPullEnd(target: DropTarget, distance: Float, speed: Float) {
            val isFar = with(density) { distance > 40.dp.toPx() || (distance > 12.dp.toPx() && speed > 700.dp.toPx()) }
            val isLeaving = isFar && target == current
            val outer = if (raised) tree.find(shown)?.parentId else tree.levelOf((state.outerPlace as? Place.InFolder)?.folderId)
            if (isLeaving) if (raised) open(outer) else onGo(state.outerPlace)
            scope.launch {
                if (isLeaving && outer != shown) pull.animateTo(with(density) { 190.dp.toPx() }, tween(SINK_MILLIS))
                // 棚の中身が変わらないときは、紐が移ってから元の高さに戻る
                else pull.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
            }
        }

        override fun onHold(target: DropTarget, at: Offset): Boolean {
            if (selecting) {
                if (canOpen(target)) openOrLeave(target)
                return false
            }
            val folder = (target as? DropTarget.Into)?.let { tree.find(it.folderId) } ?: return false
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            drag.start(folder, at) { to ->
                when (to) {
                    DropTarget.Root -> tree.canMove(folder.id, null)
                    is DropTarget.Into -> tree.canMove(folder.id, to.folderId)
                    else -> false
                }
            }
            return true
        }

        override fun onRelease() = onDrop()
    })
    val area = remember { object { var coordinates: LayoutCoordinates? = null } }

    Row(
        modifier.fillMaxWidth()
            .onSizeChanged { width = it.width }
            .background(Brush.verticalGradient(0f to colors.background.copy(alpha = 0f), 0.35f to colors.background))
            .padding(top = 28.dp)
            .onGloballyPositioned { area.coordinates = it }
            // 指を下ろしたまま棚の中身が入れ替わっても途切れないよう、栞ではなく棚の側で受け取る
            .pointerInput(drag) {
                detectSlipGestures(drag, { gestures }) { at -> area.coordinates?.takeIf { it.isAttached }?.localToRoot(at) ?: at }
            }
            .horizontalScroll(scroll)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        key(shown) {
            val here = tree.find(shown)
            val folders = listOfNotNull(here) + tree.childrenOf(here?.id)
            val first = if (here == null) 2 else 0
            fun isUp(index: Int) = risen > index && entered > index
            // ブックマークを運ぶときと、フォルダを運ぶときで、落とせる栞が違う
            val takesFolder = drag.folder != null

            @Composable
            fun slip(target: DropTarget, isFaded: Boolean = false) = Modifier
                .graphicsLayer { translationY = if (pulled == target) pull.value else 0f }
                .dropTarget(drag, target)
                .alpha(if (isFaded) 0.35f else 1f)

            if (here == null) {
                // ブックマークの移動先にはならないが、ほかの栞の位置が動かないように残しておく
                ShelfSlip(
                    "すべて", state.all.size, colors.surface,
                    selected = place == Place.All && !raised,
                    raised = takesFolder,
                    hovered = drag.hovered == DropTarget.Root,
                    risen = isUp(0),
                    modifier = slip(DropTarget.Root, isFaded = raised && !takesFolder),
                ) { if (!raised) onGo(Place.All) }
                ShelfSlip(
                    "未整理", state.counts[null] ?: 0, colors.surface,
                    selected = place == Place.Unsorted,
                    raised = raised && !takesFolder,
                    hovered = drag.hovered == DropTarget.Unsorted,
                    risen = isUp(1),
                    modifier = slip(DropTarget.Unsorted, isFaded = takesFolder),
                ) { if (selecting) onMoveSelected(null) else onGo(Place.Unsorted) }
            }
            folders.forEachIndexed { index, folder ->
                key(folder.id) {
                    val target = remember(folder.id) { DropTarget.Into(folder.id) }
                    ShelfSlip(
                        folder.name, state.counts[folder.id] ?: 0, folderColor(folder.colorIndex),
                        selected = (place as? Place.InFolder)?.folderId == folder.id,
                        raised = raised,
                        hovered = drag.hovered == target,
                        risen = isUp(first + index),
                        modifier = slip(target, isFaded = drag.folder?.id == folder.id),
                        isStacked = folder != here && tree.hasChildren(folder.id),
                        isOpening = waiting == target,
                    ) { if (selecting) onMoveSelected(folder) else onGo(Place.InFolder(folder.id)) }
                }
            }
            if (tree.canAddTo(here?.id)) {
                NewFolderSlip(
                    raised = raised && !takesFolder,
                    hovered = drag.hovered == DropTarget.NewFolder,
                    risen = isUp(first + folders.size),
                    modifier = slip(DropTarget.NewFolder, isFaded = takesFolder),
                    onClick = { onNewFolder(here?.id) },
                )
            }
        }
    }
}

private interface SlipGestures {
    fun onPull(target: DropTarget, distance: Float)
    fun onPullEnd(target: DropTarget, distance: Float, speed: Float)

    /** @return このまま栞を持ち上げて運ぶなら true */
    fun onHold(target: DropTarget, at: Offset): Boolean
    fun onRelease()
}

/** 栞の下スワイプと長押し。タップと横スクロールは、栞と棚にそのまま任せる */
private suspend fun PointerInputScope.detectSlipGestures(
    drag: DragState,
    gestures: () -> SlipGestures,
    toRoot: (Offset) -> Offset,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    if (drag.isDragging) return@awaitEachGesture
    val target = drag.slipAt(toRoot(down.position)) ?: return@awaitEachGesture

    // 指が離れるか動くまで待つ。どちらもないまま長押しの時間が過ぎたら null
    val first = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        var change: PointerInputChange
        do {
            change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull down
        } while (change.pressed && (change.position - down.position).getDistance() <= viewConfiguration.touchSlop)
        change
    }
    if (first != null) {
        val moved = first.position - down.position
        if (!first.pressed || moved.y <= abs(moved.x)) return@awaitEachGesture
        first.consume()
        val speed = VelocityTracker().apply { addPosition(first.uptimeMillis, first.position) }
        var distance = moved.y
        gestures().onPull(target, distance)
        val isReleased = followPointer(down.id) {
            speed.addPosition(it.uptimeMillis, it.position)
            distance = (it.position.y - down.position.y).coerceAtLeast(0f)
            gestures().onPull(target, distance)
        }
        gestures().onPullEnd(target, if (isReleased) distance else 0f, speed.calculateVelocity().y)
    } else if (gestures().onHold(target, toRoot(down.position))) {
        var isReleased = false
        try {
            isReleased = followPointer(down.id) { drag.moveTo(toRoot(it.position)) }
        } finally {
            if (isReleased) gestures().onRelease() else drag.stop()
        }
    } else {
        // 離したときに、タップとしても扱われないようにする
        followPointer(down.id) {}
    }
}

/** 指が離れるまで追いかける。@return 途中で取り消されずに離れたら true */
private suspend fun AwaitPointerEventScope.followPointer(id: PointerId, onMove: (PointerInputChange) -> Unit): Boolean {
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == id } ?: return false
        if (change.pressed) onMove(change)
        val isOver = !change.pressed
        change.consume()
        if (isOver) return true
    }
}

@Composable
private fun Modifier.dropTarget(drag: DragState, target: DropTarget): Modifier {
    DisposableEffect(target) { onDispose { drag.remove(target) } }
    return onGloballyPositioned { drag.place(target, it.boundsInRoot()) }
}

/** 起動時に1枚ずつ出す栞の数。画面に入るのは5〜6枚 */
private const val GREETING_SLIPS = 6

/** 階層が変わるとき、今の栞が引っ込むまでの時間 */
private const val SINK_MILLIS = 130

/** 運んだまま待って、栞の中が開くまでの時間 */
private const val OPEN_MILLIS = 650

@Composable
private fun slipHeight(selected: Boolean, raised: Boolean, hovered: Boolean, risen: Boolean) = animateDpAsState(
    navigationBarHeight() + when {
        !risen -> -navigationBarHeight()
        hovered -> 186.dp
        // 選んだだけのときも、動かしている間と同じ高さにする。分けると2段階で上がって見える
        raised -> 152.dp
        selected -> 82.dp
        else -> ShelfHeight
    },
    if (risen) spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow) else tween(SINK_MILLIS),
)

@Composable
private fun navigationBarHeight() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

@Composable
private fun ShelfSlip(
    name: String,
    count: Int,
    color: Color,
    selected: Boolean,
    raised: Boolean,
    hovered: Boolean,
    risen: Boolean,
    modifier: Modifier = Modifier,
    isStacked: Boolean = false,
    isOpening: Boolean = false,
    onClick: () -> Unit,
) {
    // 待っている間、栞が下から満ちていく。満ちると中が開く
    val filled by animateFloatAsState(
        if (isOpening) 1f else 0f,
        if (isOpening) tween(OPEN_MILLIS, easing = LinearEasing) else tween(120),
    )
    val height by slipHeight(selected, raised, hovered, risen)
    val content = contentOn(color)
    // 普段は今いる場所に、ドラッグ中は落とす先に赤い紐を出す
    val showCord = risen && if (raised) hovered else selected
    val cord = animateFloatAsState(
        if (showCord) 1f else 0f,
        // 出るときだけ弾ませる。引っ込むときに弾むと、消えた後にもう一度ちらつく
        if (showCord) spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMediumLow) else tween(130),
    )
    Column(
        modifier
            .height(height.coerceAtLeast(0.dp))
            .threadedCord { cord.value }
            .widthIn(min = 72.dp, max = 148.dp)
            .then(if (isStacked) Modifier.stackedSlip(color) else Modifier)
            .clip(remember { SlipShape() })
            .background(color)
            .drawBehind {
                val rise = size.height * filled
                drawRect(content.copy(alpha = 0.22f), Offset(0f, size.height - rise), Size(size.width, rise))
            }
            .clickable(onClick = onClick)
            .semantics {
                this.selected = selected
                if (isStacked) stateDescription = "中にフォルダがあります"
            }
            .padding(start = 14.dp, end = 14.dp, top = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            name,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            maxLines = if (raised) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = content)
    }
}

@Composable
private fun NewFolderSlip(raised: Boolean, hovered: Boolean, risen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val height by slipHeight(selected = false, raised, hovered, risen)
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .height(height.coerceAtLeast(0.dp))
            .widthIn(min = 60.dp)
            .clip(remember { SlipShape() })
            .background(if (hovered) colors.primary else colors.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(top = 24.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Icon(
            ShioriIcons.Plus,
            contentDescription = "新しいフォルダ",
            tint = if (hovered) colors.onPrimary else colors.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
    }
}
