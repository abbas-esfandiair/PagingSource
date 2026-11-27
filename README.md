# WindowPaging — High-Performance Offline-First Replacement for `PagingSource`

[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Foundation%201.12-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![JitPack](https://jitpack.io/v/abbas-esfandiair/PagingSource.svg)](https://jitpack.io/#abbas-esfandiair/PagingSource)
[![Architecture](https://img.shields.io/badge/Architecture-Modular%20%7C%20SOLID-00796B)](#modular-architecture)
[![Built With](https://img.shields.io/badge/Built%20with-Google%20Antigravity%20%2B%20Gemini%204%20Hydrogen-1A73E8)](#acknowledgments--ai--human-workflow)
[![Human Reviewed](https://img.shields.io/badge/Code%20Review-Human%20Reviewed%20%26%20Device%20Tested-2E7D32)](#acknowledgments--ai--human-workflow)

**WindowPaging** is a modular, SOLID, offline-first pagination library designed as a clean, transparent replacement for Android Jetpack Paging 3 (`PagingSource` / `RemoteMediator`).

Inspired by [*[Android] High-Performance Offline-First Paging Architecture Without Paging3*](https://medium.com/@kgbduswns/android-high-performance-offline-first-paging-architecture-without-paging3-2bd23a61f8f3) by Yeonjun Kim (Kgbduswns), WindowPaging extends the **Window Paging Engine** pattern to solve the hardest real-world requirements in **chat and messaging apps**: hybrid local + remote synchronization, gap-safe interval tracking, arbitrary **Jump-to-Item** (even when the target item is not in memory or local storage), live-tail streaming, and **zero-flicker Jetpack Compose integration**.

---

## Acknowledgments & AI + Human Workflow

> This library was architected and implemented with **Google Antigravity** using the **Gemini 4 Hydrogen** model, and thoroughly **reviewed, validated, and device-tested by a human engineer**.

---

## Why Replace `PagingSource` / Paging 3?

| Challenge | Jetpack Paging 3 (`PagingSource` + `RemoteMediator`) | WindowPaging |
| :--- | :--- | :--- |
| **In-place updates (read receipts, reactions, edits)** | Room invalidation resets `PagingSource`, triggers `REFRESH`, and risks scroll jumps/flicker. | Reactive SSOT `Flow` updates items in-place without invalidating the window. |
| **Jumping to an unloaded item (Reply / Search / Deep-link)** | `RemoteMediator` is unidirectional (`PREPEND`/`APPEND`); jumping into the middle of 10k+ remote items is awkward and fragile. | Built-in **3-Tier `jumpTo()`**: Active Window -> Local SSOT -> Remote `Around` fetch + highlight. |
| **Disconnected local cache gaps** | Naive `LIMIT` queries silently bridge missing gaps between cached slices (e.g. `#1,230` next to `#49,900`). | **`SyncSegment`** interval tracking + **`SegmentMerger`** isolate gaps and automatically merge segments once bridged. |
| **UI coupling & layout flexibility** | `PagingData` / `LazyPagingItems` black-box leaks into Compose UI; headers/dividers require workarounds. | Emits plain `@Stable` `List<Item>` inside `WindowSnapshot` / `WindowPagingUiState`. |
| **Memory control** | Opaque internal page caching/dropping. | Explicit `maxWindow` ceiling with deterministic expansion & sliding (`WindowState`). |

---

## Architecture Overview

WindowPaging is built around three core principles:

1. **Single Source of Truth (SSOT) + Gap Isolation (`SyncSegment`)**
   - All network responses and real-time events pass atomically through `LocalWindowWriter.upsertItemsAndSegments(...)` before reaching the UI via reactive `Flow`.
   - Every item has a composite deterministic `OrderedCursor(order, key)` to guarantee total ordering even when timestamps collide.
   - `SyncSegment` tracks contiguous synchronized ranges so disjoint cached islands never bleed into one another.

2. **The Window Engine (`WindowState`)**
   - Instead of opaque page numbers, the active viewport is modeled by `limit`, `anchorCursor`, `AnchorMode` (`TAIL`, `HEAD`, `FROM_START`, `FROM_END`, `AROUND`), `stepSize`, `maxWindow`, and `PagingDirection`.
   - **Incremental Expansion & Sliding**: Grows by `stepSize` until `maxWindow`, then slides cleanly while keeping heap memory strictly bounded.
   - **Live-Tail Mode (`AnchorMode.TAIL`)**: Pinned to the newest messages when at the bottom of a chat so incoming WebSocket/optimistic messages stream in live, while detaching safely when scrolling deep into history (surfacing `unreadTailCount`).

3. **Orchestration (`WindowPagingEngine`)**
   - **Stream Replacement (`flatMapLatest`)**: Switching `WindowState` or `epoch` immediately cancels stale local query subscriptions; `loadStatesFlow` is combined *downstream* of `observeWindow` so spinner state transitions never re-query SQLite.
   - **Intelligent Call Control (`IntelligentFetchDecider`)**: Checks `LocalWindowReader.countBeyond(...)` inside the active segment before making any network request—skipping remote calls completely on cache hits.
   - **Concurrency & Epoch Safety (`SingleFlightGate`)**: Per-direction mutexes prevent duplicate fetches while `jumpTo` increments `epoch` and cancels stale in-flight directional work.

```mermaid
flowchart LR
    UI["Compose UI / ViewModel"] -->|"loadMore / jumpTo / retry"| Engine["WindowPagingEngine"]
    Engine -->|"flatMapLatest(WindowState, SyncSegment)"| Reader["LocalWindowReader (SSOT)"]
    Reader -->|"Reactive Flow<List<Item>>"| Snapshot["WindowSnapshot / WindowPagingUiState"]
    Snapshot --> UI

    Engine -->|"IntelligentFetchDecider"| CacheCheck{"Contiguous local items\nenough in active segment?"}
    CacheCheck -->|"Yes (Cache Hit)"| Skip["Skip Network"]
    CacheCheck -->|"No (Miss / Boundary)"| Gate["SingleFlightGate (Mutex + Epoch)"]
    Gate -->|"Initial / Before / After / Around"| Remote["RemoteWindowFetcher"]
    Remote -->|"Atomic Transaction"| Writer["LocalWindowWriter + SegmentMerger"]
    Writer -->|"DB Invalidation"| Reader
```

---

## Modular Architecture

Dependencies point strictly inward toward `:windowpaging-core` abstractions (**Dependency Inversion** & **Interface Segregation**):

```mermaid
flowchart TD
    App[":app (Room + 10k Chat Demo)"] --> Compose[":windowpaging-compose"]
    App --> Core[":windowpaging-core"]
    Compose --> Core
    Testing[":windowpaging-testing"] --> Core
```

| Module | Purpose | Dependencies |
| :--- | :--- | :--- |
| **`:windowpaging-core`** | Pure Kotlin engine: `WindowPagingEngine`, `WindowState`, `SyncSegment`, `SegmentMerger`, `WindowQuerySlicer`, `IntelligentFetchDecider`, `SingleFlightGate`, and segregated `LocalWindowReader`/`LocalWindowWriter`/`RemoteWindowFetcher` ports. | Pure Kotlin + `kotlinx-coroutines-core` (Zero Android/Room/Compose) |
| **`:windowpaging-compose`** | Jetpack Compose integration: `@Stable` `WindowPagingUiState`, `rememberWindowPagingListState`, bidirectional `snapshotFlow` prefetching with jump-settling lock, live-tail pinning, `WindowPagingLazyColumn`, and draw-phase `Modifier.windowJumpHighlight`. | `:windowpaging-core` + Compose Foundation/Runtime |
| **`:windowpaging-testing`** | Deterministic test toolkit: `InMemoryWindowStore`, `FakeRemoteWindowFetcher`, and `RecordingDiagnostics`. | `:windowpaging-core` |
| **`:app`** | Reference offline-first Chat app using Room keyset queries (zero `OFFSET`), a 10,000-message `SimulatedChatServer`, Jump-to-Reply (`#42`, `#1500`, `#5000`), offline simulation, and a live Engine/Segment Inspector. | `:windowpaging-core`, `:windowpaging-compose`, Room, Material 3 |

---

## Getting Started

### 1. Add JitPack & Dependencies

In your root `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

In your app or module `build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.github.abbas-esfandiair.PagingSource:windowpaging-core:1.0.0")
    implementation("com.github.abbas-esfandiair.PagingSource:windowpaging-compose:1.0.0")

    testImplementation("com.github.abbas-esfandiair.PagingSource:windowpaging-testing:1.0.0")
}
```

*(Or if you are working directly inside a multi-module monorepo, use `project(":windowpaging-core")`, `project(":windowpaging-compose")`, and `project(":windowpaging-testing")`.)*

### 2. Define Your `ItemAdapter`

Tell the engine how to extract a stable unique key and deterministic sort order from your model:

```kotlin
object ChatMessageAdapter : ItemAdapter<ChatMessage, String, Long> {
    override fun keyOf(item: ChatMessage): String = item.id
    override fun orderOf(item: ChatMessage): Long = item.sequence
}
```

### 3. Implement Storage & Remote Ports

- Implement `LocalWindowStore<Item, K, O>` (or separate `LocalWindowReader` and `LocalWindowWriter`) backed by Room, SQLDelight, or any reactive local store.
  - See [RoomChatWindowStore.kt](app/src/main/java/ir/ahe/abbas/pagingsource/data/local/RoomChatWindowStore.kt) and [ChatDao.kt](app/src/main/java/ir/ahe/abbas/pagingsource/data/local/ChatDao.kt) for a full $O(\log N)$ Room composite-index keyset query reference (no `OFFSET`).
- Implement `RemoteWindowFetcher<Item, K, O>` handling `Initial`, `Before`, `After`, and `Around` requests.

### 4. Create and Start `WindowPagingEngine` in Your ViewModel

```kotlin
val pagingEngine = WindowPagingEngineFactory.create(
    scope = viewModelScope,
    config = WindowConfig(
        initialSize = 30,
        stepSize = 30,
        maxWindow = 120,
        prefetchDistance = 8,
        jumpHalfWindow = 25,
        displayOrder = DisplayOrder.DESCENDING, // Ideal for reverseLayout = true chat
        defaultAnchorMode = AnchorMode.TAIL,
    ),
    adapter = ChatMessageAdapter,
    localStore = store,
    remoteFetcher = remoteServer,
)

viewModelScope.launch {
    pagingEngine.start(syncWithRemoteIfCached = true)
}
```

Available operations on `WindowPagingEngine`:
- `loadMore(PagingDirection.PREVIOUS | PagingDirection.NEXT)`
- `jumpTo(targetKey)` (handles in-window, local SSOT, and remote `Around` automatically)
- `jumpToLatest()`
- `upsertLiveItems(items)` & `replaceOptimisticItem(oldKey, newItem)`
- `retry(direction)` & `refresh(clearLocalCache)`

### 5. Bind to Jetpack Compose

Use `rememberWindowPagingListState` with standard `LazyColumn` (or `WindowPagingLazyColumn`) and zero-recomposition `Modifier.windowJumpHighlight`:

```kotlin
val snapshot by viewModel.pagingEngine.snapshot.collectAsStateWithLifecycle()
val uiState = snapshot.toUiState()

val listState = rememberWindowPagingListState(
    engine = viewModel.pagingEngine,
    keyExtractor = { it.id },
    reverseLayout = true,
)

LazyColumn(
    state = listState.lazyListState,
    reverseLayout = true,
) {
    items(
        items = uiState.items,
        key = { it.id },
    ) { message ->
        val highlightAlpha = rememberJumpHighlightAlpha(
            isHighlighted = listState.highlightedKey == message.id,
        )
        MessageBubble(
            message = message,
            modifier = Modifier.windowJumpHighlight(
                color = MaterialTheme.colorScheme.secondary,
                cornerRadius = 14.dp,
                alphaProvider = highlightAlpha,
            ),
        )
    }
}
```

---

## Sample Chat App (`:app`)

Run the `:app` module on an Android device or emulator to explore every feature interactively:

- **10,000-Message History**: Simulated remote backend (`#1 .. #10000`) with persistent Room SSOT cache.
- **Jump-to-Reply & Arbitrary Search**: Tap reply quotes pointing to `#42`, `#1500`, or `#5000`, or enter any message number (`1..10000`) to watch 3-tier `jumpTo` load missing intervals and preserve gaps cleanly.
- **Offline Simulation**: Toggle offline mode in the top bar to verify instant local window rendering and clean `Error` / `Retry` states without shrinking cached windows.
- **Live Incoming & Optimistic Send**: Send messages or trigger simulated WebSocket arrivals while pinned at live tail or scrolled into history (`unreadTailCount` + FAB to jump to latest).
- **Live Engine Inspector**: Collapsible debug card displaying real-time `AnchorMode`, `isSliding`, `SyncSegment` ranges, `CacheHits / RemoteCalls`, and `Last Jump` resolution tier.

---

## Building & Testing

Run all JVM unit tests, Compose unit tests, and build the `:app` debug APK:

```bash
./gradlew :windowpaging-core:test :windowpaging-compose:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
```

On Windows PowerShell:

```powershell
.\gradlew.bat :windowpaging-core:test :windowpaging-compose:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug --console=plain
```

### Verified Test Suites
- `:windowpaging-core:test` — `WindowPagingEngineTest`, `WindowStateTest`, `SegmentMergerTest` (expansion, sliding, intelligent call control, 3-tier jump-to-item, boundary jumps, gap merging, overnight warm restart, live tail isolation, in-place mutation, error/retry, epoch cancellation)
- `:windowpaging-compose:testDebugUnitTest` — `WindowComposeStateTest`
- `:app:testDebugUnitTest` — `SimulatedChatServerTest`, `ExampleUnitTest`
