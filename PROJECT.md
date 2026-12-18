# Material Hack Project Deep Dive

This document describes how Material Hack is structured and how its major runtime paths actually behave. It is the implementation companion to the feature-oriented [README](README.md) and the chronological change ledger in [CHANGES_SINCE_FORK.md](CHANGES_SINCE_FORK.md).

The emphasis is on current behavior, including accidental behavior and structural debt. Where narrative documentation and code disagree, this document follows the code.

## 1. Project identity and scope

Material Hack is a fork of the dormant Materialistic Hacker News client. It remains a native Android client for Hacker News rather than a general-purpose news reader. There is no application backend: content comes from the public Hacker News Firebase API, the Algolia HN Search API, direct article websites, and HTML scraping of `news.ycombinator.com`.

Current build identity from [app/build.gradle](app/build.gradle#L5-L15):

- `applicationId`: `io.github.mxmilkiib.materialistic`
- version: `4.1.2`, version code `84`
- `BuildConfig.LATEST_RELEASE`: `84`
- compile SDK: 34
- target SDK: 34
- minimum SDK: 24
- Java and Kotlin toolchain: 17

Toolchain versions are split rather than centralised in a version catalog:

- Gradle wrapper 8.7 in [gradle-wrapper.properties](gradle/wrapper/gradle-wrapper.properties)
- Android Gradle Plugin 8.5.2 and Kotlin 1.9.24 in the root [build.gradle](build.gradle#L1-L12)
- Dagger 2.51.1, Retrofit 2.11.0, OkHttp 4.12.0, Room 2.6.1, and lifecycle 2.8.4 in the `ext` block of [app/build.gradle](app/build.gradle#L82-L88)

There is no `gradle/libs.versions.toml` file in the current tree.

Debug builds append the `.debug` application ID suffix and `-debug` version suffix in [app/build.gradle](app/build.gradle#L44-L49). This lets release and debug builds coexist, but it also means authorities and permissions that use `${applicationId}` differ between the two installs.

## 2. Source tree and scale

At the time of writing, `app/src/main/java` contains 142 Java/Kotlin files and 20,561 lines including comments and blank lines. The practical package map is:

| Area | File count | Responsibility |
|---|---:|---|
| root package | 61 direct | activities, fragments, view models, DI graph, application bootstrap, static utilities |
| `accounts` | 5 | HN form client, account authenticator, user service interface |
| `annotation` | 2 | source-retention annotations such as `Synthetic` and `PublicApi` |
| `appwidget` | 5 | home-screen widget provider, service, configuration, refresh job |
| `data` | 27 direct, 28 recursive | API clients, item models, Room, sync, local cache, providers |
| `data/android` | 1 | Android-backed `LocalCache` implementation |
| `ktx` | 1 | Kotlin extension helpers |
| `preference` | 7 | custom preference widgets and theme preference implementation |
| `widget` | 29 direct, 33 recursive | adapters, custom views, decorations, WebView classes, touch helpers |
| `widget/preference` | 4 nested | preference-aware custom view support |

The largest files are also the main complexity centres:

| File | Lines | Main responsibility |
|---|---:|---|
| [WebFragment.java](app/src/main/java/io/github/mxmilkiib/materialistic/WebFragment.java) | 806 | embedded article/readability/PDF browser |
| [AppUtils.java](app/src/main/java/io/github/mxmilkiib/materialistic/AppUtils.java) | 757 | broad static utility surface |
| [StoryRecyclerViewAdapter.java](app/src/main/java/io/github/mxmilkiib/materialistic/widget/StoryRecyclerViewAdapter.java) | 700 | story-list rows, swipe actions, save/vote/refresh behavior |
| [Preferences.java](app/src/main/java/io/github/mxmilkiib/materialistic/Preferences.java) | 619 | preference facade, theme resolution, preference observers |
| [HackerNewsItem.java](app/src/main/java/io/github/mxmilkiib/materialistic/data/HackerNewsItem.java) | 576 | API model, tree links, mutable UI state, parceling, display formatting |
| [SyncDelegate.java](app/src/main/java/io/github/mxmilkiib/materialistic/data/SyncDelegate.java) | 534 | recursive offline synchronization |
| [ItemActivity.java](app/src/main/java/io/github/mxmilkiib/materialistic/ItemActivity.java) | 521 | item detail host and actions |

The root package still concentrates activities, adapters, dependency injection, and lifecycle glue. A feature or layer split remains desirable, but no such boundary currently exists.

## 3. High-level runtime architecture

The application is activity-centred rather than single-activity. Most screens are separate activities; reusable list/detail behavior is shared through abstract base activities and fragments.

```text
LauncherActivity / drawer / shortcut / search / share / deep link / widget
        |
        v
Activity layer
  BaseStoriesActivity subclasses    BaseListActivity subclasses    ItemActivity
        |                                  |                         |
        v                                  v                         v
ListFragment <-------------------- shared list behavior ----> ItemPagerAdapter
        |                                                        /           \
        v                                                       v             v
StoryRecyclerViewAdapter                                  ItemFragment    WebFragment
        |                                                       |             |
        +---------------- ItemManager/Readability/UserServices -+-------------+
                                      |
                                      v
                         Retrofit + OkHttp + HTTP cache
                                      |
              +-----------------------+-----------------------+
              |                       |                       |
      HN Firebase API         Algolia HN API          HN HTML/article web
```

Persistence is parallel to this flow rather than a central repository layer:

- Room stores saved/read/readable state in [MaterialisticDatabase.java](app/src/main/java/io/github/mxmilkiib/materialistic/data/MaterialisticDatabase.java).
- OkHttp stores HTTP response cache entries.
- WebView and `.mht` archives store rendered article data.
- SharedPreferences stores settings, drafts, deferred-sync IDs, sort state, and the active username.
- AccountManager stores Hacker News accounts and reusable passwords.
- In-memory `HackerNewsItem` instances store expansion state, rank, vote state, parent/child links, and previous/next sibling IDs.

There is no single source-of-truth repository. UI objects mutate parcelable item models directly, while database URI events later reconcile favorite and viewed state.

## 4. Bootstrap and dependency injection

### 4.1 Application bootstrap

The custom [Application](app/src/main/java/io/github/mxmilkiib/materialistic/Application.java) does two distinct things:

1. `attachBaseContext()` constructs the Dagger graph in [Application.java](app/src/main/java/io/github/mxmilkiib/materialistic/Application.java#L38-L44).
2. `onCreate()` initialises process-wide behavior in [Application.java](app/src/main/java/io/github/mxmilkiib/materialistic/Application.java#L46-L66):
   - applies day/night mode from preferences
   - copies the search sort preference into static `AlgoliaClient.sSortByTime`
   - enables StrictMode logging in debug builds
   - loads the global default typeface through `FontCache`
   - registers an account-change listener that clears the active username if that account disappears
   - initialises the host-based ad blocker asynchronously
   - registers a Wi-Fi connectivity callback that schedules sync with a null item ID; that null ID drains deferred saved-item syncs

The Wi-Fi callback is registered even when offline sync is disabled, but `SyncDelegate.scheduleSync` returns immediately unless the master offline preference is enabled. `Application.onTerminate()` unregisters the callback, although `onTerminate` is not a reliable production lifecycle callback on Android.

`Application.TYPE_FACE` is deliberately static global typeface state. It is convenient but couples process-wide rendering to initialisation order.

### 4.2 Dagger graph shape

[AppComponent](app/src/main/java/io/github/mxmilkiib/materialistic/AppComponent.java) is `@Singleton` and installs:

- [ActivityModule](app/src/main/java/io/github/mxmilkiib/materialistic/ActivityModule.java) - application context and AccountManager
- [DataModule](app/src/main/java/io/github/mxmilkiib/materialistic/DataModule.java) - item/user managers, account write services, network clients, schedulers, database/DAOs, local cache, sync scheduler
- [UiModule](app/src/main/java/io/github/mxmilkiib/materialistic/UiModule.java) - popup menus, custom tabs, key delegate, dialog builders, resources, action-view resolver

Despite the name, [ActivityComponent](app/src/main/java/io/github/mxmilkiib/materialistic/ActivityComponent.java) is not activity-scoped. It is a Dagger subcomponent with no activity instance module. It is essentially a large registry of `inject(...)` methods for activities, fragments, adapters, services, job services, and widget classes. Injection is manual through `InjectableActivity`, fragment base classes, or explicit component calls.

Several nominally UI-level objects are process-wide singletons:

- `CustomTabsDelegate` holds one warm browser connection/session for the process. It has no activity refcounting: one overlapping activity can unbind the shared connection while another is still active, and concurrent binds before the first service connection completes can overwrite the stored connection object and leave an earlier binding untracked.
- `KeyDelegate` is singleton but stores per-activity scrollable/appbar state through attach/detach calls.
- `ResourcesProvider` is singleton and returns typed arrays that callers must recycle.
- `PopupMenu` and `AlertDialogBuilder` implementations are unscoped factory-like dependencies.

This is simple and effective for a small app, but it is not a modern per-screen scoped architecture.

## 5. Navigation and activity structure

### 5.1 Entry points

[LauncherActivity](app/src/main/java/io/github/mxmilkiib/materialistic/LauncherActivity.java) is a no-display router. It maps the launch preference to one of the section activities and finishes itself. Supported direct targets are top, best, hot (implemented by `PopularActivity`), new, ask, show, jobs, and saved. The `last` preference value is not in that map; it falls back to top, while `DrawerActivity` uses `last` only to decide whether back at the task root should move the task to the background.

Other entry points:

- static app shortcuts for top/new/favorite/submit in [shortcuts.xml](app/src/main/res/xml/shortcuts.xml)
- Hacker News `/item` deep links into [ItemActivity](app/src/main/java/io/github/mxmilkiib/materialistic/ItemActivity.java)
- Hacker News `/user` deep links into [UserActivity](app/src/main/java/io/github/mxmilkiib/materialistic/UserActivity.java)
- internal `${applicationId}://item/<id>` and `${applicationId}://user/<id>` links generated by [AppUtils.createItemUri](app/src/main/java/io/github/mxmilkiib/materialistic/AppUtils.java#L599-L605) and [AppUtils.createUserUri](app/src/main/java/io/github/mxmilkiib/materialistic/AppUtils.java#L607-L613)
- share-sheet text into [SubmitActivity](app/src/main/java/io/github/mxmilkiib/materialistic/SubmitActivity.java)
- home-screen widget rows into item detail
- toolbar/system search into [SearchActivity](app/src/main/java/io/github/mxmilkiib/materialistic/SearchActivity.java)

The shortcut XML hardcodes the release package as `targetPackage`, so shortcut intents are not adjusted for the `.debug` application ID.

### 5.2 Section activities

Story sections are shallow activity subclasses:

- [ListActivity](app/src/main/java/io/github/mxmilkiib/materialistic/ListActivity.java) - top stories
- [NewActivity](app/src/main/java/io/github/mxmilkiib/materialistic/NewActivity.java) - newest stories, with forced-network mode for opened detail/item lookups but not for the initial list request
- [BestActivity](app/src/main/java/io/github/mxmilkiib/materialistic/BestActivity.java) - best stories
- `ShowActivity`, `AskActivity`, and `JobsActivity` - same pattern for their fetch modes
- [PopularActivity](app/src/main/java/io/github/mxmilkiib/materialistic/PopularActivity.java) - Algolia popularity ranges
- [FavoriteActivity](app/src/main/java/io/github/mxmilkiib/materialistic/FavoriteActivity.java) - Room-backed saved stories
- [SearchActivity](app/src/main/java/io/github/mxmilkiib/materialistic/SearchActivity.java) - Algolia search, or the HN null-filter legacy path when the query is empty; that path fetches new stories rather than top stories

Most HN sections inherit from [BaseStoriesActivity](app/src/main/java/io/github/mxmilkiib/materialistic/BaseStoriesActivity.java), which wires the HN item manager and abstract fetch mode into the list fragment, tracks refresh timestamps for the subtitle, and clears detail selection after refresh. Cache mode defaults to `MODE_DEFAULT` in [BaseListActivity](app/src/main/java/io/github/mxmilkiib/materialistic/BaseListActivity.java). `NewActivity` overrides that mode to forced-network for detail/item lookup, but `BaseStoriesActivity` does not pass the activity cache mode into `ListFragment`, so neither the initial new-story ID request nor ordinary row-shell hydration is forced to network by that override. Pull-to-refresh is the path that switches the list fragment and its row adapter to network mode. `PopularActivity`, `FavoriteActivity`, and `SearchActivity` inherit directly from `BaseListActivity` because their filtering/data selection differs.

### 5.3 Drawer behavior

[DrawerActivity](app/src/main/java/io/github/mxmilkiib/materialistic/DrawerActivity.java) owns the flat navigation drawer. It launches section activities with `FLAG_ACTIVITY_REORDER_TO_FRONT`, so returning to a section can reorder an existing activity rather than always creating a fresh one. It also manages the active account row, user profile shortcut, logout confirmation, settings, feedback, and about navigation.

The drawer is not a source of truth for app state. It is a navigation shell duplicated into each `DrawerActivity` subclass.

## 6. Story-list pipeline

### 6.1 Fetch modes and client selection

`ListFragment` receives two important fragment arguments:

- `EXTRA_ITEM_MANAGER` - a class name selecting HN, Algolia search, or Algolia Popular
- `EXTRA_FILTER` - either a HN fetch mode, an Algolia query, or an Algolia Popular range

[ListFragment](app/src/main/java/io/github/mxmilkiib/materialistic/ListFragment.java) injects all three named `ItemManager` implementations and selects one by comparing class names. HN fetch modes are defined by [ItemManager](app/src/main/java/io/github/mxmilkiib/materialistic/data/ItemManager.java): top, new, ask, show, jobs, and best. A null filter is also meaningful to `HackerNewsClient`: it selects the legacy new-stories path used by old widgets and by an empty `SearchActivity`, not the top-stories endpoint.

[StoryListViewModel](app/src/main/java/io/github/mxmilkiib/materialistic/StoryListViewModel.java) performs list retrieval through the blocking `ItemManager.getStories(filter, cacheMode)` overload, wrapped in `Observable.fromCallable` and subscribed on the IO scheduler. It exposes `LiveData<Pair<Item[], Item[]>>`. The first element is the previous response and the second is the current response.

The observer in `ListFragment` processes both non-null pair elements in order. On a refresh this means the old list is applied once and the new list is then applied. That double application is part of how the adapter reconstructs a diff baseline, even though it is not an explicit state machine.

The view model intentionally suppresses errors and does not emit an error state. In practice the blocking HN and Algolia implementations also convert IO failures and null response bodies into empty arrays, so the null-response error-view branch in `ListFragment` is effectively unreachable with the current managers. Failed refreshes generally leave stale content or produce an empty list rather than a typed network error. If an initial load does throw before any value is emitted, `refreshStories` continues to no-op because it requires an existing LiveData value.

### 6.2 Cache-mode semantics

`ItemManager` exposes three cache modes:

- `MODE_DEFAULT` - normal cache policy
- `MODE_CACHE` - prefer force-cache where implemented
- `MODE_NETWORK` - force network

The semantics are not uniform:

- asynchronous item lookup honours `MODE_CACHE` by trying the forced-cache item endpoint and falling back to the normal endpoint
- blocking item lookup treats `MODE_CACHE` the same as `MODE_DEFAULT`
- story-list lookup only distinguishes `MODE_NETWORK`; `MODE_CACHE` is effectively default behavior
- widget blocking retrieval uses `MODE_NETWORK`

Pull-to-refresh switches the fragment and row adapter to `MODE_NETWORK`. [NewActivity](app/src/main/java/io/github/mxmilkiib/materialistic/NewActivity.java) uses network mode for detail/comment hydration reached through its item screens, but not for its initial list ID request or ordinary row-shell hydration. Its submission-triggered `EXTRA_REFRESH` path also reuses the fragment's current cache mode rather than forcing network. [FavoriteActivity](app/src/main/java/io/github/mxmilkiib/materialistic/FavoriteActivity.java) uses `MODE_CACHE` when opening saved rows. Because of the asymmetric implementation above, that favorite-item mode is meaningful for asynchronous hydration but not for blocking item lookup.

### 6.3 Ranked adapter and shell hydration

[StoryRecyclerViewAdapter](app/src/main/java/io/github/mxmilkiib/materialistic/widget/StoryRecyclerViewAdapter.java) stores items in a `SortedList` ordered by `rank`. HN list endpoints return ID arrays, converted into shells with rank but no content. Algolia results similarly become shells. Binding detects an unhydrated shell using `localRevision`, then individually calls `getItem(...)`. A successful response mutates the shell through `HackerNewsItem.populate(...)`.

Important implications:

- there is one network call for the ID list plus one call per visible story shell
- HTTP caching is essential, not incidental
- failed hydration leaves `localRevision` at `0`; the base adapter does not endlessly retry that row
- `HackerNewsItem` is simultaneously API model and mutable presentation state

Refresh highlighting is narrower than the preference name suggests. `setUpdated` compares old and new lists and records inserted stories plus upward rank moves. Because fresh list entries are shells, it does not meaningfully diff score or comment-count changes. The highlight means "newly inserted" or "promoted", not a full content-change diff. There is also a batching bug: `onInserted(position, count)` records only `items[position]`, so contiguous multi-item insertions are undercounted.

### 6.4 Row interactions

Story rows support:

- tap to open detail
- configurable left/right swipe actions: vote, save, refresh, share, or none
- long-click/popup actions
- save/unsave with snackbar undo
- account selection/login when voting requires credentials
- custom-tabs preloading through `mayLaunchUrl` during binding
- insertion/promotion highlighting
- optional automatic mark-as-viewed while scrolling down

Automatic mark-as-viewed defaults off. When enabled, each downward scroll event marks `findFirstVisibleItemPosition() - 1` as viewed, effectively the row just passed above the viewport. It is a scroll-position heuristic rather than a visibility-duration or read-completion measure.

Rows have two distinct click paths. The main row click calls `MultiPaneListener.onItemSelected`, so [BaseListActivity](app/src/main/java/io/github/mxmilkiib/materialistic/BaseListActivity.java) decides among multi-pane display, `ItemActivity`, and external/custom-tab opening according to the story-display and external-browser preferences. The comment button instead uses `ListRecyclerViewAdapter.openItem(...)`, which always includes `EXTRA_OPEN_COMMENTS=true` and therefore forces the detail screen onto the comments tab.

There are several correctness hazards in row actions and binding:

- `VoteCallback.onDone` increments score and clears pending state regardless of whether the form post returned success or failure; only the toast/animation branch distinguishes the result
- when the adapter is in its filtered "show new only" state, item count comes from `mAdded` but `getItem(position)` still indexes the complete `SortedList`; `mAdded` is an `ArraySet`, not an ordered positional projection, so row positions and data can diverge badly in that mode
- `ListRecyclerViewAdapter` passes `mCardViewEnabled` and `isSelected(...)` to `ItemViewHolder.bind(...)` in the opposite order from the method declaration. Card layout state therefore controls row checkmark/selection elevation, while actual selection state controls card padding, margins, and flattening. In practice flat mode loses normal selection highlighting and card mode can mark/elevate every row while still flattening unselected rows.

### 6.5 Multi-pane selection

[BaseListActivity](app/src/main/java/io/github/mxmilkiib/materialistic/BaseListActivity.java) has two modes:

- single pane: opening a story starts `ItemActivity`, or opens an external/custom-tab browser when the external-browser preference and non-comment story mode call for it
- multi pane: a detail container beside the list embeds the same `ItemPagerAdapter` used by `ItemActivity`

Multi-pane is controlled by the `multi_pane` boolean: false in `values/bools.xml`, true only in `values-w820dp-land/bools.xml`. Selecting a story in multi-pane mode marks it viewed through `SessionManager`. The class includes an explicit workaround to unbind orphaned ViewPager fragments after rotation, reflecting the complexity of embedding a fragment pager beside a list fragment.

## 7. Item detail, comments, and article content

### 7.1 ItemActivity and pager composition

[ItemActivity](app/src/main/java/io/github/mxmilkiib/materialistic/ItemActivity.java) accepts a parcelable item or resolves an item ID from deep links. It observes Room URI events for favorite changes, handles voting, sharing, fullscreen state, and constructs the pager.

[ItemPagerAdapter](app/src/main/java/io/github/mxmilkiib/materialistic/widget/ItemPagerAdapter.java) allocates up to three fragment slots but reports either one or two tabs:

- position 0: [ItemFragment](app/src/main/java/io/github/mxmilkiib/materialistic/ItemFragment.java) for comments
- position 1: [WebFragment](app/src/main/java/io/github/mxmilkiib/materialistic/WebFragment.java) for article or full text

In `ItemActivity`, the count collapses to one only for story items with no HTML text when the external-browser preference is enabled. In that case the activity shows a separate external-article button instead of an in-app article tab. Multi-pane detail always passes `showArticle=true`, so it keeps two tabs regardless of that preference. Comments are not stories, so comment detail also gets two tabs: comments and full text. The second tab title is `article` for stories and `full_text` for non-story items.

Retapping a selected tab scrolls that tab to top. Fullscreen state is coordinated through `FullscreenViewModel`, hiding appbar/tab chrome and, in multi-pane mode, hiding the list.

Nested comments reuse the same `ItemActivity`; a comment can become the root item of a new detail screen. There is no fixed limit to this activity nesting.

### 7.2 Lazy loading reality

[LazyLoadFragment](app/src/main/java/io/github/mxmilkiib/materialistic/LazyLoadFragment.java) uses an `EXTRA_EAGER_LOAD` argument. The default pager tab starts eager; the other tab waits until selected. If the lazy-load preference is disabled, every fragment starts eager.

Despite the class comment mentioning Wi-Fi, there is no Wi-Fi check in the implementation. Load timing is controlled only by the initial eager flag, tab selection, fragment lifecycle, and the lazy-load preference.

### 7.3 Comment tree representation

`HackerNewsItem.getKidItems()` constructs child shells lazily in [HackerNewsItem.java](app/src/main/java/io/github/mxmilkiib/materialistic/data/HackerNewsItem.java#L379-L400), assigning level, rank, and previous/next sibling IDs. `getNeighbour(...)` interprets these links for four-direction thread navigation. These relationships are the basis for keyboard/volume-key navigation.

Comment screens select one of two presentation modes using `pref_comment_display`:

- single page - [SinglePageItemRecyclerViewAdapter](app/src/main/java/io/github/mxmilkiib/materialistic/widget/SinglePageItemRecyclerViewAdapter.java)
- multi page - [MultiPageItemRecyclerViewAdapter](app/src/main/java/io/github/mxmilkiib/materialistic/widget/MultiPageItemRecyclerViewAdapter.java)

`ItemFragment` detaches the old adapter before replacing it because adapters own a level-color `TypedArray` and an `ItemTouchHelper`.

### 7.4 Single-page comment expansion

The single-page adapter maintains:

- a flat visible item list
- an ID-to-item map
- a set of expanded item IDs

Expanding a parent inserts its direct child shells into the visible list. Collapsing recursively removes descendants. Swiping right on a parent toggles expansion. Depth colors come from `R.array.color_codes`; opacity and indent behavior are preference-controlled. A null footer entry terminates the list.

The implementation is not a fully immutable tree projection. Auto-expansion occurs during row binding, expansion state and item collapse state can diverge, and collapse/re-expand behavior depends on mutable objects already present in the adapter. State is parcelable across recreation, but the authoritative content still lives in mutable `HackerNewsItem` instances.

### 7.5 Comment rows and truncation

[ItemRecyclerViewAdapter](app/src/main/java/io/github/mxmilkiib/materialistic/widget/ItemRecyclerViewAdapter.java) provides common row machinery:

- lazy hydration of shell comments
- own-user highlighting
- dead-comment styling
- vote/reply/share actions
- maximum-line truncation
- animated `read more` expansion proportional to line count
- line-height application

Single-page binding also supports temporary lock windows while animated scrolling is underway. Locked rows are cleared rather than fully bound, then rebound when scrolling becomes idle. This is manual performance coordination rather than unidirectional UI state.

### 7.6 WebFragment modes

[WebFragment](app/src/main/java/io/github/mxmilkiib/materialistic/WebFragment.java) handles several mutually exclusive content modes:

1. direct article mode - loads the item URL in WebView
2. readability mode - parses article HTML and injects generated HTML with `loadDataWithBaseURL`
3. text mode - renders HN self-post/comment text through `AppUtils.wrapHtml`
4. PDF mode - downloads the PDF and renders it with bundled PDF.js
5. offline/archive mode - replays WebView cache or `.mht` archives when appropriate

HN URLs bypass readability and render the item text. Readability parse failure falls back to direct article loading after showing a failure toast. WebView settings enable JavaScript in both remote-page and locally generated readability/text modes.

The article WebView owns vertical scrolling in both normal preview and fullscreen modes. The custom [WebView](app/src/main/java/io/github/mxmilkiib/materialistic/widget/WebView.java) extends `NestedScrollWebView`, so it keeps a normal bounded viewport while still participating in `CoordinatorLayout` nested scrolling for appbar collapse and expansion. There is no outer `NestedScrollView` and no `wrap_content` WebView measurement mode. Fullscreen moves the existing content container into the fullscreen frame rather than changing the WebView viewport height or transferring scroll ownership.

### 7.7 PDF bridge

PDF rendering is not delegated to an external viewer. A WebView download listener watches for MIME type `application/pdf`; when seen, [FileDownloader](app/src/main/java/io/github/mxmilkiib/materialistic/data/FileDownloader.java) downloads the original story URL into cache storage rather than the URL argument supplied by the download listener. The fragment then loads bundled PDF.js through `WebViewAssetLoader` at the app-assets origin. This is correct for a story that is itself a PDF, but wrong for a PDF link followed inside another article.

`PdfBridge` uses a `WebMessagePort` JSON protocol rather than `addJavascriptInterface`:

- `getSize` returns the file length
- `getChunk` reads a byte range through `RandomAccessFile` and returns base64
- `onLoad` and `onFailure` post callbacks back to the main thread

This avoids a JavaScript-interface attack surface but makes binary rendering depend on WebView messaging and base64 overhead. Chunk reading uses `RandomAccessFile.readFully(...)` and clamps the requested end offset to the file size, so short reads and terminal partial chunks do not truncate data. Negative, empty, or begin-after-EOF ranges still return an empty string.

### 7.8 WebView caching and archives

The custom [WebView](app/src/main/java/io/github/mxmilkiib/materialistic/widget/WebView.java) subclass contains a reload/history workaround: it can load `about:blank` first and then the pending URL in `onPageFinished`, preventing unwanted history accumulation.

[CacheableWebView](app/src/main/java/io/github/mxmilkiib/materialistic/widget/CacheableWebView.java) extends this with `.mht` web-archive behavior:

- at 100% load progress, saves a web archive named from the URL hash in cache storage
- can force cache-only loading when offline
- archives can be replayed later, including by [OfflineWebActivity](app/src/main/java/io/github/mxmilkiib/materialistic/OfflineWebActivity.java)

Article availability therefore depends on three overlapping mechanisms: OkHttp cache, WebView cache, and explicit `.mht` archive. They are related but not unified.

## 8. Data layer

### 8.1 Model taxonomy and local revisions

The model hierarchy is deliberately small but overloaded:

- [WebItem](app/src/main/java/io/github/mxmilkiib/materialistic/data/WebItem.java) is the parcelable display contract needed by detail screens: title, URL, type, author/time formatting, favorite state, and ID.
- [Item](app/src/main/java/io/github/mxmilkiib/materialistic/data/Item.java) extends that contract with hydration, tree relationships, comment state, vote state, rank, revision, collapse state, and mutable display state.
- [HackerNewsItem](app/src/main/java/io/github/mxmilkiib/materialistic/data/HackerNewsItem.java) is the only network-backed `Item` implementation. It represents stories, jobs, polls, and comments.
- [Favorite](app/src/main/java/io/github/mxmilkiib/materialistic/data/Favorite.java) is a lightweight `WebItem` projection of a saved Room row. It is always treated as a story even though the saved item may originally have been another type.
- [UserItem](app/src/main/java/io/github/mxmilkiib/materialistic/data/UserItem.java) implements the parcelable user-profile contract and converts submitted IDs into item shells.

The `Favorite`/`WebItem` distinction is not merely taxonomic. `Favorite` does not implement `Item`, yet [ItemActivity](app/src/main/java/io/github/mxmilkiib/materialistic/ItemActivity.java) reads `EXTRA_ITEM` through the typed parcelable helper with `Item.class` even though the destination field is `WebItem`. On Android 13+ the typed platform API returns null for that type mismatch. Since `mItemId` is assigned only when the parcel is non-null, a single-pane favorite opened through an intent loses the parcelable object and never establishes the item ID needed to hydrate it. Multi-pane detail is less exposed because it passes the in-memory `WebItem` directly to `ItemPagerAdapter` rather than round-tripping it through `ItemActivity`.

`HackerNewsItem.localRevision` is central to shell hydration, but it is not exclusively a hydration version. New shells start at `-1`, meaning content is missing. Adapters set revision `0` when a fetch starts and `populate(...)` sets it to `1` on success. A failed fetch therefore remains at `0`: not empty enough to fetch again, but not populated enough to bind. `StoryRecyclerViewAdapter` also reuses the same field as a favorite-state generation: add/remove events write the adapter's current `mFavoriteRevision` into `item.localRevision`, clearing favorites increments that adapter-level generation, and binding treats an item whose revision is lower than the current generation as not favorite. Successful hydration resetting the field to `1` can therefore discard newer favorite-generation information. Hydration state and favorite invalidation are orthogonal concerns compressed into one mutable integer.

### 8.2 HackerNewsClient

[HackerNewsClient](app/src/main/java/io/github/mxmilkiib/materialistic/data/HackerNewsClient.java) is both an `ItemManager` and `UserManager`. It exposes dual asynchronous/blocking APIs for:

- six list endpoints: top, new, best, ask, show, jobs
- item endpoint
- user endpoint

The Retrofit interface declares RxJava `Observable` variants and blocking `Call` variants. Cache behavior is encoded with headers:

- normal 30-minute cache override
- force cache: `only-if-cached, max-stale=Integer.MAX_VALUE`
- force network: `no-cache`

Asynchronous methods subscribe on the injected IO scheduler and observe on the main scheduler. Item responses are zipped with viewed and favorite state before delivery. Blocking methods catch `IOException` and return empty arrays or null rather than throwing.

### 8.3 Algolia search and popular

[AlgoliaClient](app/src/main/java/io/github/mxmilkiib/materialistic/data/AlgoliaClient.java) queries the Algolia HN API. Search can sort by relevance/popularity or recency using the static `sSortByTime` field. Algolia hits are converted into rank-ordered `HackerNewsItem` shells. Full item and comment hydration still delegates to the HN Firebase API.

[AlgoliaPopularClient](app/src/main/java/io/github/mxmilkiib/materialistic/data/AlgoliaPopularClient.java) subclasses `AlgoliaClient` and maps range filters to minimum timestamps:

- last 24 hours
- past week
- past month, approximated as four weeks
- past year

`PopularActivity` persists the selected range and passes it as the fragment filter.

### 8.4 Network construction

[NetworkModule](app/src/main/java/io/github/mxmilkiib/materialistic/NetworkModule.java) creates the shared OkHttp client with:

- a 20 MiB disk cache
- traffic tagging socket factory
- a network interceptor intended to rewrite cache-control responses for HN and Algolia hosts
- an application interceptor forcing cache behavior when offline for those hosts
- HTTP body logging in debug builds

`CacheOverrideNetworkInterceptor` is intended to rewrite response cache headers for the two API hosts so responses can be retained for roughly 30 minutes. In practice it reuses `CACHE_CONTROL_MAX_AGE_30M`, a Retrofit `@Headers` string that already contains the `Cache-Control:` prefix, as the header value. The emitted response header is therefore effectively `Cache-Control: Cache-Control: max-age=1800`, so the intended rewrite is malformed and should not be relied on. Actual caching depends on request cache directives, origin response headers, and explicit forced-cache paths. `ConnectionAwareInterceptor` does correctly apply `CacheControl.FORCE_CACHE` when connectivity is absent.

[RestServiceFactory](app/src/main/java/io/github/mxmilkiib/materialistic/data/RestServiceFactory.java) layers Gson and optional RxJava3 support over that call factory. The Rx call adapter is created with `Schedulers.io()`, while plain Retrofit `Call.enqueue` callbacks use a main-thread posting executor by default. `SyncDelegate` is the exception: it supplies an inline executor that lowers the current thread to background priority before running the callback.

A separate no-redirect call factory is provided for `UserServicesClient` because login/submission logic depends on inspecting redirects and cookies rather than blindly following them.

Release builds disable HTTP body logging. Debug builds can log sensitive form posts, including HN credentials, because account operations are ordinary HTML form submissions.

### 8.5 Readability

[ReadabilityClient](app/src/main/java/io/github/mxmilkiib/materialistic/data/ReadabilityClient.java) provides asynchronous and worker-thread parse methods. The implementation:

1. checks Room for cached `Readable` content
2. fetches article HTML if absent
3. parses using readability4j
4. stores parsed content
5. emits empty content on parse/fetch failure rather than propagating a rich error

A two-argument `@WorkerThread` overload also exists, but production sync uses the callback overload. The worker overload should not be assumed to block until parsing completes: the Retrofit Rx call adapter is created with an IO scheduler, so the network portion can continue asynchronously after `subscribe()` returns.

### 8.6 File downloads

[FileDownloader](app/src/main/java/io/github/mxmilkiib/materialistic/data/FileDownloader.java) downloads binary files into the app cache directory. It derives a cache file name from a SHA-256 digest of the full URL plus a sanitized, truncated last path segment, reuses an existing file, writes the response body through Okio, and posts callbacks on the main thread.

Canonical-path validation canonicalizes the cache root and enforces a separator boundary. Unsuccessful HTTP responses and empty bodies are reported as failures, and partial output is removed rather than being reused later. Full-URL digest names prevent same-named downloads from different origins colliding in practice, while retaining the basename only as a diagnostic suffix.

## 9. Room persistence and the URI event bus

### 9.1 Schema

[MaterialisticDatabase](app/src/main/java/io/github/mxmilkiib/materialistic/data/MaterialisticDatabase.java) is Room database version 4 with three nested entity types:

- `SavedStory` in table `saved` - item ID, URL, title, time
- `ReadStory` in table `read` - item ID
- `Readable` in table `readable` - item ID and parsed content

Migration 3 to 4 renames legacy upstream tables by creating new tables, copying rows, and dropping the old tables:

- `favorite` to `saved`
- `viewed` to `read`
- `readability` to `readable`

The entity primary keys are independent auto-generated row IDs, not HN item IDs. `itemid` has no unique constraint. Since `OnConflictStrategy.REPLACE` only replaces on a primary-key/unique conflict, inserting a new object normally creates another row rather than upserting by item ID. Some queries use `LIMIT 1`; `SavedStoriesDao.selectByItemId` does not. Strict one-row-per-item semantics are not enforced.

### 9.2 DAOs and cache facade

DAOs expose a mixture of LiveData, cursor, and synchronous methods. [Cache.kt](app/src/main/java/io/github/mxmilkiib/materialistic/data/android/Cache.kt) implements `LocalCache` over those DAOs. It supplies favorite/read/readability operations to UI and sync code while hiding SQL details.

[FavoriteManager](app/src/main/java/io/github/mxmilkiib/materialistic/data/FavoriteManager.kt) adds higher-level behavior:

- add/remove/clear saved stories
- query favorite state
- maintain a cursor-backed list for `FavoriteFragment`
- export saved stories to `materialistic-export.txt` through FileProvider
- post export notifications when notification permission is granted
- trigger offline sync when an item is saved

The export format is plain text: title, original URL, HN item URL, then a blank line between entries. It is not a structured backup format. Export has a null-query defect: the unfiltered favorites screen passes a null filter, while `FavoriteManager.export` force-unwraps the query inside the Rx chain. The error is swallowed as `Uri.EMPTY`, so exporting all favorites can silently fail rather than producing a file. Favorite clearing has different null handling: null or empty clears every saved row, while a non-empty filter deletes by SQL `LIKE` matching against the stored title rather than by item ID or URL.

### 9.3 MutableLiveData<Uri> as an event bus

The database object also contains a process-local `MutableLiveData<Uri>`. Events are encoded as content-like URIs such as:

- `content://io.github.mxmilkiib.materialistic/saved/add/<id>`
- `content://io.github.mxmilkiib.materialistic/saved/remove/<id>`
- `content://io.github.mxmilkiib.materialistic/saved/clear`
- `content://io.github.mxmilkiib.materialistic/read/<id>`

These URIs are never resolved through a content provider. They are event labels only, so the hardcoded release-package authority is mostly cosmetic rather than an IPC authority. The actual provider declarations use `${applicationId}` in the manifest, although some adjacent XML metadata still hardcodes release-package authorities or component names.

`setLiveValue` calls `setValue(uri)` and then immediately `setValue(null)`, making the object a one-shot event stream rather than persistent state. This happens on the main thread. Observers include item detail, story rows, favorite screens, and list fragments. Consequences:

- events are process-local and not durable
- type and item ID are encoded in path segments rather than typed data
- consumers parse strings manually
- a missed event is not replayed
- database schema/state and UI events are coupled inside the database singleton

## 10. Offline synchronization

### 10.1 Scheduling entry points

Offline sync is opt-in through `pref_saved_item_sync`, default false. Saving a favorite triggers [SyncScheduler](app/src/main/java/io/github/mxmilkiib/materialistic/data/SyncScheduler.java), a thin wrapper around [SyncDelegate.scheduleSync](app/src/main/java/io/github/mxmilkiib/materialistic/data/SyncDelegate.java). A job is constructed from offline preferences:

- whether comments should sync, default true when master sync is enabled
- whether article pages should sync, default true
- whether readability should sync, default true
- whether completion notifications should post, default false
- whether sync is restricted to Wi-Fi, controlled by the `pref_offline_data` `SimpleSpinnerPreference` with values `wifi` and `default`; the default is `wifi`, meaning Wi-Fi-only

The application-level Wi-Fi callback schedules sync with a null item ID. In that path `SyncDelegate` drains deferred IDs stored in the package-specific `_syncpreferences` SharedPreferences file.

### 10.2 Dual scheduling mechanism

There are two sync paths:

1. [ItemSyncJobService](app/src/main/java/io/github/mxmilkiib/materialistic/data/ItemSyncJobService.java) using `JobScheduler`
2. [ItemSyncService](app/src/main/java/io/github/mxmilkiib/materialistic/data/ItemSyncService.java) and `ItemSyncAdapter`, an `AbstractThreadedSyncAdapter` running in a separate `:sync` process

A non-empty item ID uses `JobScheduler`. If the current connection satisfies the Wi-Fi preference, the job is given an immediate override deadline. A null/empty ID instead attempts the legacy account/sync-adapter framework. If no HN account exists, the app creates a synthetic account named `Materialistic`; otherwise it reuses the first HN account as the sync account.

The legacy path is internally inconsistent. `ContentResolver.requestSync` uses `SyncContentProvider.PROVIDER_AUTHORITY`, defined as `BuildConfig.APPLICATION_ID + ".syncprovider"`. However [syncadapter.xml](app/src/main/res/xml/syncadapter.xml) declares `android:contentAuthority="io.github.mxmilkiib.materialistic.provider"` - a different authority even in release builds - and hardcodes the release account type. The requested authority/account pair therefore does not match the registered sync-adapter metadata, so the deferred-item drain path cannot be treated as working without runtime evidence or repair.

`SyncDelegate.Job` serializes into both `PersistableBundle` and ordinary `Bundle` forms because of these dual mechanisms. Job IDs are the integer item ID where possible, falling back to `String.hashCode()`.

### 10.3 Sync execution

`SyncDelegate` uses Retrofit `Call` variants rather than the normal asynchronous Rx path. For each item it:

1. removes the deferred marker
2. records item progress
3. optionally parses readability
4. optionally warms article cache/archive
5. recursively schedules child comment IDs

Cache-first execution calls `cachedItem(...).execute()` synchronously. If a cached item exists, recursion continues synchronously. If it does not, the network item call is enqueued. Retrofit callbacks run through an executor that sets background thread priority and then runs inline; because OkHttp invokes callbacks on its own dispatcher threads, network recursion is effectively background work despite the executor not creating threads itself.

The JobScheduler path calls `performSync` on the main thread. Therefore cache hits and the initial forced-cache `execute()` can perform disk/cache IO on the main thread, and large cached comment trees can recurse there. In debug this is exactly the kind of work StrictMode logs. In the legacy sync-adapter path, execution starts on a sync-adapter worker thread instead.

Article caching differs by thread/path:

- on the main thread, sync creates a hidden `CacheableWebView` and loads the article so the archive can be written
- on a background thread, it starts [WebCacheService](app/src/main/java/io/github/mxmilkiib/materialistic/data/WebCacheService.java); service startup itself is marshalled to the main thread, where the hidden WebView can warm the cache/archive before the service stops itself. Sync immediately records article progress as 100 when starting the service, so completion does not prove that archiving finished. The service does not explicitly destroy that WebView after `stopSelf`

Progress is based on immediate child count even though synchronization recurses through descendants. The source itself carries a TODO noting that progress may never reach max. A one-minute handler timeout force-stops sync work. Additional behavior to keep in mind:

- recursive descendants can overcount or undercount relative to the initial maximum; cached recursion is also ordinary call-stack recursion, so very deep threads can amplify both main-thread IO and stack-depth risk
- timeout invokes `stopSync`, but that does not cancel in-flight Retrofit calls or guarantee that already-started recursion terminates; it mainly disables future per-item entry, cancels the notification, removes the timeout message, and destroys the direct WebView if present
- sync errors are intentionally quiet unless completion notification logic is active
- deferred IDs are simple boolean keys in SharedPreferences, not a structured work queue
- there is no WorkManager constraint/backoff layer and no foreground-service implementation in the manifest

### 10.4 Notifications

The sync notification channel is `downloads`, low importance. Sync posts progress notifications without checking `POST_NOTIFICATIONS`; on Android 13+ the app declares the permission but does not appear to contain a runtime request flow. Favorite export does check the permission before posting. As a result, notification behavior depends on system grants and may be silent even when sync notifications are enabled.

## 11. Accounts, voting, replies, and submission

### 11.1 Authentication model

[UserServicesClient](app/src/main/java/io/github/mxmilkiib/materialistic/accounts/UserServicesClient.java) does not use an official write API because Hacker News does not provide one. It scrapes and posts HTML forms on `news.ycombinator.com` using Jsoup and the no-redirect OkHttp client.

Login posts `acct`, `pw`, optional `creating`, and `goto` form fields. A 302 redirect is treated as success; HTTP 200 is parsed as a login error page. There is no persistent cookie jar or typed session object. After validation, [LoginActivity](app/src/main/java/io/github/mxmilkiib/materialistic/LoginActivity.java) stores the account in Android AccountManager with account type equal to the application ID and stores the password as the reusable AccountManager password.

The active username is separately stored in SharedPreferences. Multi-account selection/add/remove UI lives in [AppUtils](app/src/main/java/io/github/mxmilkiib/materialistic/AppUtils.java). Drawer logout only clears that active-username preference; it does not remove the AccountManager account or its stored password. Account removal is a separate account-chooser operation. The Android-account integration is thin: [AccountAuthenticator](app/src/main/java/io/github/mxmilkiib/materialistic/accounts/AccountAuthenticator.java) implements `addAccount` by returning an intent to `LoginActivity`, while remaining authenticator operations inherit empty/unsupported behavior. `LoginActivity` extends a local copy of the framework authenticator-activity pattern so it can still use the app's injectable activity base class.

This model is functional but brittle:

- HN HTML changes can break parsing
- credentials are stored as reusable passwords
- form responses must be interpreted heuristically
- debug network logging can expose credentials
- vote/submission errors are inferred from redirects and response bodies rather than typed API errors

### 11.2 Session state versus viewed state

[SessionManager.kt](app/src/main/java/io/github/mxmilkiib/materialistic/data/SessionManager.kt) is not a login-session manager despite its name. It tracks viewed/read state through `LocalCache` and posts read events after marking an item viewed.

There is no equivalent persistent login-session manager. The app-level account listener only clears the active username if that account no longer exists; it does not manage or invalidate a HN session. Actual HN authentication remains server/form behavior with credentials supplied on each write operation.

### 11.3 Voting and replies

Vote and reply requests include username and password as form fields on every operation. They do not reuse a session cookie.

Story-list voting mutates local item state optimistically through `incrementScore`, `voted`, and `pendingVoted` in [HackerNewsItem.java](app/src/main/java/io/github/mxmilkiib/materialistic/data/HackerNewsItem.java#L500-L519). As noted in the story-list section, that adapter callback currently increments score even when the service reports an unsuccessful response. `ItemActivity` voting follows a different path: it only shows a toast and tints the vote button on success, without updating the item score or vote state. Comment-row voting is narrower still: it reports success/failure by toast and does not mutate the comment model or run the story-row score animation.

[ComposeActivity](app/src/main/java/io/github/mxmilkiib/materialistic/ComposeActivity.java) posts replies. Drafts are stored per parent item in the `<package>_drafts` SharedPreferences file. Sending saves the current text as a draft before posting. The success callback deletes the draft whenever the service calls `onDone`, including a false/authentication-failure result; only the throwable error path retains it. Settings can clear all drafts.

### 11.4 Submission

[SubmitActivity](app/src/main/java/io/github/mxmilkiib/materialistic/SubmitActivity.java) handles both direct submission and shared text. It attempts to extract a trailing URL from shared text using a fuzzy regex. If the shared content itself is already a URL, it creates a temporary WebView and uses the page title callback as a suggested submission title.

Submission is a two-post scrape flow:

1. POST `/submit` with credentials and scrape hidden `fnid` plus the response cookie
2. POST `/r` with `fnid`, `fnop`, title, and either URL or text

A redirect to `/newest` is success. A redirect to `/item?id=...` is interpreted as an already-submitted condition carrying the existing item URI. After success the app routes back to `NewActivity` with a refresh extra.

This is one of the clearest examples of the HTML-scraping architecture leaking into activity flow.

## 12. Preferences, themes, typography, and layout customization

### 12.1 Preference storage model

[Preferences](app/src/main/java/io/github/mxmilkiib/materialistic/Preferences.java) is a static facade over SharedPreferences. Keys are string resources rather than a typed schema. Preference reads are performed directly at call sites.

Preferences are organised into XML screens:

- [preferences_appearance.xml](app/src/main/res/xml/preferences_appearance.xml)
- [preferences_behaviour.xml](app/src/main/res/xml/preferences_behaviour.xml)
- [preferences_offline.xml](app/src/main/res/xml/preferences_offline.xml)
- quick-settings variants for appearance/comments/readability
- [preferences_widget.xml](app/src/main/res/xml/preferences_widget.xml) for home-screen widgets

[PreferencesActivity](app/src/main/java/io/github/mxmilkiib/materialistic/PreferencesActivity.java) cycles through appearance, behaviour, and offline sections using previous/next menu actions. [SettingsActivity](app/src/main/java/io/github/mxmilkiib/materialistic/SettingsActivity.java) provides section shortcuts and maintenance operations such as clearing search recents, resetting settings, and clearing drafts. Although `SettingsActivity` is exported for the `APPLICATION_PREFERENCES` action, the manifest guards it with `android.permission.WRITE_SECURE_SETTINGS`; ordinary external applications cannot hold that permission, so the exported entry point is effectively unavailable while internal navigation remains unaffected.

`Preferences.Observable` watches selected keys and reports whether a key is context-changing. The context-changing set currently contains theme, story text size, comment text size, global font, global font weight, and automatic day/night. It does not include comment-specific font or comment font weight even though `ItemFragment` subscribes to those keys. Those changes therefore take the cheaper adapter-refresh path rather than recreating the typeface-aware layout inflater. Because the comment typeface is captured when the adapter attaches and creates its inflater, such changes do not fully apply to the current comment adapter until the fragment/adapter is recreated.

### 12.2 Theme system

The theme picker is implemented by [ThemePreference](app/src/main/java/io/github/mxmilkiib/materialistic/preference/ThemePreference.java). The registry contains 18 themes:

- light
- dark
- black
- sepia
- green
- solarized
- solarized dark
- violet
- ocean
- rose
- monokai
- nord
- crimson
- forest
- midnight
- sand
- dracula
- dark orange

Themes are either `DarkSpec` or `DayNightSpec`. Day/night-capable themes use `AppTheme_DayNight` and can support automatic day/night mode. Dark-only themes use `AppTheme_Dark`. Each spec can lazily create translucent variants. Selecting a non-day/night theme disables the automatic day/night dependent preference.

Theme application occurs before normal activity content setup in `ThemedActivity`. The base activity also observes theme and automatic-day/night preference changes: day/night changes update `AppCompatDelegate` immediately, and activities recreate either immediately while resumed or on the next resume after a background change. Both paths call `AppUtils.restart(activity, transition)`; despite its parameter, that helper ignores the transition flag and simply calls `recreate()`.

### 12.3 Typography

The app has independent typography controls for:

- story list font, weight, text size, and line height
- comment font, weight, text size, and line height
- readability font, text size, and line height

There are 14 bundled font files plus a default/system-font option. `font_options` and `font_values` in [arrays.xml](app/src/main/res/values/arrays.xml) contain 15 aligned entries. [FontCache](app/src/main/java/io/github/mxmilkiib/materialistic/FontCache.java) loads asset typefaces once per process. Font weight/style is synthesized with `Typeface.create(base, style)`; the project does not bundle separate bold or italic font files. Changing the global font rewrites `Application.TYPE_FACE`, but changing only the global font weight does not recompute that static typeface, so story-list weight changes can require process recreation even though the key is treated as context-changing.

Text size values range from -2 through +4 and map to `AppTextSize_*` styles. Comment text size also supports an empty/auto value that inherits the story text size. Readability typeface and size fall back to global choices when their specific preferences are empty.

### 12.4 Layout customization

Appearance preferences cover more than color and font:

- card or flat story-row presentation, defaulting to flat
- compact or standard story rows, defaulting to standard; compact rows use a fixed 44dp score-column width rather than the configurable width below
- compact title size, default 15sp with 13-17sp choices, and compact subtitle size, default 12sp with 10-14sp choices; both are further offset by the global story text-size choice
- score-column width, default 64dp with a 44-80dp seekbar range in standard rows
- row divider visibility, default enabled
- card elevation, default 2dp with a 0-8dp seekbar range
- card padding, default 8dp with none/4dp/8dp/16dp choices
- comment indent width, default 24 with a 12-36 seekbar range, plus optional indent wrapping at depth 6, 8, 10, or 12; unlike score-column width, card elevation, and card padding, this integer is assigned directly as a pixel margin with no dp-to-px conversion, so the effective visual width is density-dependent and much narrower than 24dp on high-density screens
- comment depth-color opacity, default 100 percent on a 0-100 seekbar
- thread indicator visibility, default enabled
- story/comment/readability line height, with story and comment choices of 0.9/1.0/1.2/1.5 and readability choices of 0.9/1.2/1.5/2.0

These settings are read by view constructors/adapters rather than through a declarative theme-only system. Consequently layout behavior is distributed across `StoryView`, adapters, custom preference widgets, and static preference helpers.

### 12.5 Launcher icons

[AppIconUtils](app/src/main/java/io/github/mxmilkiib/materialistic/AppIconUtils.java) toggles the default launcher component and seven activity aliases using `PackageManager.setComponentEnabledSetting`. The available colors are orange/default, purple, green, blue, red, teal, pink, and indigo. Icon preference changes mutate package component state rather than swapping resources dynamically. The alias class names are hardcoded to the source namespace rather than derived from it, but this is not a `.debug` mismatch: the merged debug manifest still uses those same component class names even though the runtime application package gains the `.debug` suffix. `ComponentName(runtimePackage, namespaceClassName)` therefore still matches the manifest. The fragility is duplication if the namespace is ever renamed, not the current debug suffix.

## 13. Widgets and platform integration

### 13.1 Home-screen widget

The widget stack lives in `appwidget` and consists of:

- [WidgetProvider](app/src/main/java/io/github/mxmilkiib/materialistic/appwidget/WidgetProvider.java)
- [WidgetService](app/src/main/java/io/github/mxmilkiib/materialistic/appwidget/WidgetService.java)
- [WidgetConfigActivity](app/src/main/java/io/github/mxmilkiib/materialistic/appwidget/WidgetConfigActivity.java)
- [WidgetHelper](app/src/main/java/io/github/mxmilkiib/materialistic/appwidget/WidgetHelper.java)
- [WidgetRefreshJobService](app/src/main/java/io/github/mxmilkiib/materialistic/appwidget/WidgetRefreshJobService.java)

Each widget instance uses a named SharedPreferences file keyed by app-widget ID. The current configuration UI exposes top, best, or a custom Algolia query. A missing section value from a legacy widget configuration falls through as a null filter and therefore uses the blocking legacy new-stories path. The layout can be default/transparent, dark, or light. Rows open item detail through a PendingIntent template using internal item URIs.

Refresh uses `JobScheduler` with a configurable period, defaulting to six hours. `WidgetService` uses network-mode blocking retrieval in `onDataSetChanged` and caps display at ten rows. Hot-count coloring is derived from score/comment thresholds.

The manual refresh broadcast action is built from `BuildConfig.APPLICATION_ID`, while the manifest intent filter hardcodes the release package action. In debug builds the explicit package-targeted broadcast may therefore fail to match the receiver filter even though component-internal scheduling still works through the job service. [appwidget_info.xml](app/src/main/res/xml/appwidget_info.xml) does hardcode the `WidgetConfigActivity` class name, but that is not a debug mismatch: `android:configure` is a class name and Android combines it with the widget provider's runtime package, while the underlying Java class package does not change in debug builds.

### 13.2 Search suggestions

[SearchRecentSuggestionsProvider](app/src/main/java/io/github/mxmilkiib/materialistic/data/SearchRecentSuggestionsProvider.java) backs toolbar/system search suggestions. [SearchActivity](app/src/main/java/io/github/mxmilkiib/materialistic/SearchActivity.java) truncates existing recent-query history to nine entries before saving a new query, yielding a maximum of ten. Empty search input selects the HN manager with a null filter; the blocking HN story-list path treats that as the legacy new-stories endpoint rather than top stories. Non-empty input uses Algolia. The sort toggle writes both the preference and static `AlgoliaClient.sSortByTime`. [searchable_stories.xml](app/src/main/res/xml/searchable_stories.xml) hardcodes the release-package suggestion authority, so system-provided suggestions are mismatched in debug builds even though the provider declaration itself uses `${applicationId}`.

### 13.3 File sharing and export

Favorite export writes through a FileProvider and posts a notification whose action opens a share chooser. The FileProvider authority uses `BuildConfig.APPLICATION_ID + ".fileprovider"` and therefore is correct in both release and debug builds.

### 13.4 Backup and network security

Backup is effectively disabled:

- the manifest sets `android:allowBackup="false"`
- [backup.xml](app/src/main/res/xml/backup.xml) is an empty full-backup-content file
- [data_extraction_rules.xml](app/src/main/res/xml/data_extraction_rules.xml) excludes the entire root for cloud backup and device transfer

[network_security_config.xml](app/src/main/res/xml/network_security_config.xml) disables cleartext traffic and trusts system certificates only. Article loading inside WebView still depends on target-site behavior, but the platform-level baseline is no cleartext traffic.

### 13.5 Ad blocking

[AdBlocker](app/src/main/java/io/github/mxmilkiib/materialistic/AdBlocker.java) asynchronously loads the bundled `pgl.yoyo.org.txt` host list into a static synchronized set. It recursively walks parent domains until it finds a match. [AdBlockWebViewClient](app/src/main/java/io/github/mxmilkiib/materialistic/widget/AdBlockWebViewClient.java) substitutes an empty `text/plain` resource for blocked hosts. This is host-based blocking, not cosmetic filtering or a content-blocker API. Loading has no readiness gate, so very early WebView requests can be evaluated against an empty or partially populated host set.

### 13.6 Volume-key and thread navigation

[KeyDelegate](app/src/main/java/io/github/mxmilkiib/materialistic/KeyDelegate.java) implements optional volume-key navigation. It can scroll item/page increments, collapse/expand the appbar, and jump to top on long press. Comment-thread navigation uses previous/next/parent/first-child relationships encoded into `HackerNewsItem` shells. Optional vibration and smooth scrolling are controlled from behavior preferences.

Because `KeyDelegate` is a process-wide singleton, correctness depends on every activity consistently attaching/detaching and rebinding the current scrollable before key events.

### 13.7 Localisation

The source tree contains the base `values` resources plus 28 locale-specific `values-*` directories, giving 29 advertised language targets when English is included. Locale selection is system-driven: there is no in-app language picker, no `AppCompatDelegate.setApplicationLocales` call, and no runtime `Locale` override.

Coverage is not actually complete. `values/strings.xml` currently defines 347 string/plural entries; each locale file defines 288 of them. The same 59 entries are absent across all translations, mostly newer appearance, typography, swipe-feedback, compact-layout, and navigation strings. Android falls back to base English for those entries. `MissingTranslation` is suppressed in [lint.xml](lint.xml#L25), so lint does not surface the gap.

There is also a packaging mismatch for Indonesian. The source directory is `values-in`, the legacy Android/Java qualifier, but [app/build.gradle](app/build.gradle#L26-L28) lists `id` in `resConfigs`. The assembled debug APK's resource configurations contain neither `in` nor `id`, so Indonesian resources are currently stripped during packaging even though they exist in source. The effective packaged language count is therefore 28 including English, not the advertised 29. This is a build-configuration correctness issue, not merely missing documentation.

## 14. User profiles, feedback, about, and repository integration

[UserActivity](app/src/main/java/io/github/mxmilkiib/materialistic/UserActivity.java) is a translucent bottom-sheet profile screen. It resolves usernames from extras or user deep links, loads the HN user endpoint, displays karma/creation/about information, and lists submitted item shells in a `SubmissionRecyclerViewAdapter`. Individual submissions hydrate through the normal item pipeline.

Comment submissions open [ThreadPreviewActivity](app/src/main/java/io/github/mxmilkiib/materialistic/ThreadPreviewActivity.java). Its adapter seeds the selected comment and then recursively prepends parent shells as rows bind, hydrating those shells through the normal item pipeline. Despite the name, this reconstructs the ancestor chain leading to the comment; it is not a complete sibling/comment-tree preview. Story submissions instead open ordinary `ItemActivity` detail.

[FeedbackActivity](app/src/main/java/io/github/mxmilkiib/materialistic/FeedbackActivity.java) builds a pre-filled GitHub issue URL for `mxmilkiib/material-hack`, appending device manufacturer/model, SDK level, and app version code. It opens the URL externally rather than submitting through an API.

[ReleaseNotesActivity](app/src/main/java/io/github/mxmilkiib/materialistic/ReleaseNotesActivity.kt) is a dialog-themed WebView that renders the HTML in `values/non_translatable.xml`. `BaseListActivity` offers it through an update snackbar when the stored `pref_latest_release` is older than `BuildConfig.LATEST_RELEASE`; first installs are treated as already seen. The bundled release-notes HTML still describes `Material Hack 3.4-wip`, so the mechanism is active but its content is stale for version 4.1.2.

The about screen and licenses/privacy content live under resources and `docs/`. They are informational rather than architectural documentation.

## 15. Build, verification, and CI reality

### 15.1 Local build commands

Use JDK 17 and the Android SDK path. On this machine the working pattern is:

```bash
JAVA_HOME=/usr/lib/jvm/java-17-openjdk ANDROID_HOME=/opt/android-sdk ./gradlew assembleDebug
JAVA_HOME=/usr/lib/jvm/java-17-openjdk ANDROID_HOME=/opt/android-sdk ./gradlew testDebugUnitTest
```

`assembleDebug` has been verified successfully in this working tree. `testDebugUnitTest` has also passed.

`assembleRelease` does not currently have an unsigned fallback. The release signing config always uses `KEYSTORE_FILE` or falls back to `keystore.jks` in [app/build.gradle](app/build.gradle#L35-L41), and the release build type always applies that signing config in [app/build.gradle](app/build.gradle#L50-L54). Without the keystore or environment variables, local release assembly fails. README text implying automatic unsigned local release output is stale.

### 15.2 ProGuard/R8 behavior

Release builds enable minification and resource shrinking in [app/build.gradle](app/build.gradle#L50-L53), but [app/proguard-rules.pro](app/proguard-rules.pro) broadly keeps all classes and interfaces under `io.github.mxmilkiib.materialistic` and disables obfuscation. The practical effect is closer to dependency stripping/resource shrinking than obfuscation.

There is a stale keep rule for `WebFragment$PdfAndroidJavascriptBridge`; the active implementation uses `PdfBridge` and WebMessagePort instead.

### 15.3 Tests

The test suite currently consists of six JVM test files and 40 `@Test` methods, all under `app/src/test`. They use JUnit 4, Robolectric, Mockito, MockWebServer, and AndroidX test helpers. The test files are:

- `UserServicesClientTest`
- `FileDownloaderTest`
- `HackerNewsClientTest`
- `RestServiceFactoryTest`
- `SyncDelegateParseItemIdTest`
- `StoryListViewModelTest`

There is no `app/src/androidTest` directory and no instrumentation-test suite in the current tree. There is also no custom `TestApplication.java` under `app/src/test`.

Coverage is useful but narrow: client parsing/cache behavior, download path validation, job-ID parsing, and the story-list view model are represented; most activity, WebView, widget, sync, and account flows are not end-to-end tested.

### 15.4 Lint

[lint.xml](lint.xml) suppresses or downgrades several checks, including missing translations, check-result warnings, restricted API use, resource-type false positives, overdraw, and query-permission visibility. `abortOnError false` is set in [app/build.gradle](app/build.gradle#L56-L64). There is no explicit `checkReleaseBuilds false` line in the current Gradle file. Lint is therefore advisory in practice, but not through the exact configuration sometimes repeated in older notes.

### 15.5 CI workflow

The only visible workflow is [build.yml](.github/workflows/build.yml). Important facts:

- it triggers only on pushes of tags matching `v*`
- there is no push-to-master or periodic workflow in the current tree
- it sets up JDK 17 Temurin and the Android SDK
- it decodes `secrets.KEYSTORE_BASE64` into `app/keystore.jks` when available
- it builds debug and release APKs, renames them to `material-hack-debug.apk` and `material-hack-release.apk`, and uploads them as artifacts with 14-day retention
- a second job creates a GitHub release through `softprops/action-gh-release`

If the keystore secret is absent, there is no unsigned-release path: Gradle still resolves the fallback `keystore.jks`, so the release build is expected to fail. The claimed delayed master build in [CHANGES_SINCE_FORK.md](CHANGES_SINCE_FORK.md) does not match the visible workflow triggers. Treat release CI as unproven until a tagged build has run successfully with the required secrets.

## 16. Structural debt and correctness hazards

This section consolidates the debt that matters most when changing the code.

### 16.1 Architectural concentration

- The root package mixes application bootstrap, DI, activities, fragments, adapters, and view models.
- [AppUtils](app/src/main/java/io/github/mxmilkiib/materialistic/AppUtils.java) is a broad static utility dependency magnet.
- [Preferences](app/src/main/java/io/github/mxmilkiib/materialistic/Preferences.java) is a large static preference facade.
- [HackerNewsItem](app/src/main/java/io/github/mxmilkiib/materialistic/data/HackerNewsItem.java) combines API data, display formatting, parceling, tree links, favorite/viewed state, vote state, and expansion state.

### 16.2 Mutable item shells and adapter state

Shell hydration mutates objects already displayed by adapters. This is memory-efficient and simple, but ownership is unclear. A row can observe state changes through direct mutation, adapter invalidation, LiveData list replacement, or database URI events depending on the state type. `localRevision` worsens that ambiguity by doubling as both hydration state and a favorite-invalidation generation in story lists.

Two positional/state defects make story rows particularly sensitive to adapter changes: filtered "show new only" mode reports the size of `mAdded` but still indexes the complete `SortedList`, and `ItemViewHolder.bind(...)` receives card-mode and selection booleans in the opposite order from its declaration. Those defects are described in detail in the story-list section because they affect ordinary row rendering rather than being purely structural concerns. The comment-indent preference also assigns its integer directly as a pixel margin with no dp-to-px conversion, so comment layout is not display-density invariant despite presenting the value as a width control. The `Favorite`/`Item` typed-parcelable mismatch described in the model section is another high-priority compatibility defect because the Android 13+ typed read produces null before `mItemId` is assigned, leaving no item-ID fallback.

### 16.3 Silent failure paths

Several important flows suppress errors:

- story-list refresh errors are not emitted as error state by `StoryListViewModel`
- blocking API implementations convert IO failures into empty arrays/null
- failed shell hydration marks revision `0`, preventing repeated retry for that adapter instance
- readability failures often become empty article text followed by direct article fallback
- the HN/Algolia cache-override interceptor emits malformed `Cache-Control` values, so an important caching assumption fails silently
- several item-detail and comment hydration error callbacks are empty, leaving stale/blank UI without a typed error
- exporting all favorites can collapse to `Uri.EMPTY` because the unfiltered null query is force-unwrapped and then swallowed
- sync completion/progress can diverge from actual recursive work

### 16.4 Persistence schema weakness

Saved/read/readable rows do not enforce uniqueness on HN item ID. Replacement conflict strategies do not provide intuitive upsert behavior because the database primary key is an independent row ID. Cleanup or schema migration should be considered before relying on strict one-row-per-item semantics.

### 16.5 Sync threading and legacy compatibility

The sync framework contains both JobScheduler and the legacy account/sync-adapter process. JobService execution starts on the main thread and can perform recursive cache IO there. The legacy sync metadata is internally inconsistent even in release builds because [syncadapter.xml](app/src/main/res/xml/syncadapter.xml) names `.provider` while runtime requests `.syncprovider`. Account/authenticator wiring also has release/debug edge cases: the authenticator service permission string is hardcoded to the release package in [AndroidManifest.xml](app/src/main/AndroidManifest.xml), while declared permissions use `${applicationId}`, and [authenticator.xml](app/src/main/res/xml/authenticator.xml) hardcodes the release account type.

### 16.6 WebView and scraping fragility

Article rendering depends on WebView behavior, cache behavior, `.mht` support, JavaScript messaging, and target-site markup. Account/vote/submission behavior depends on HN HTML forms and redirects. These are external unstable interfaces even though they are central to app behavior.

### 16.7 Static and process-global state

Notable mutable statics/singletons include:

- `AlgoliaClient.sSortByTime`
- `Application.TYPE_FACE`
- singleton `CustomTabsDelegate`
- singleton `KeyDelegate`
- singleton database instance
- static ad-host set in `AdBlocker`

These simplify wiring but make lifecycle, tests, multi-process behavior, and concurrent screen state harder to reason about.

### 16.8 Application-ID drift

Several integration points still hardcode the release package even though debug builds append `.debug`:

- shortcut target packages in [shortcuts.xml](app/src/main/res/xml/shortcuts.xml); the hardcoded target classes are still the real namespace class names
- the widget refresh broadcast action
- search-suggestion authority in [searchable_stories.xml](app/src/main/res/xml/searchable_stories.xml)
- authenticator permission/account type metadata
- sync-adapter account type metadata, in addition to its release-independent authority mismatch

Some are harmless in release-only use, but together they make the debug installation an incomplete proxy for release platform behavior.

### 16.9 Documentation drift

The project has improved substantially since the fork, but not all documents have been updated at the same time. Specific drift found while writing this document:

- README file/package counts are stale
- README font/theme counts are stale
- README and CHANGES describe translations as full even though 59 newer strings currently fall back to English in every locale
- README implies unsigned local release fallback that does not exist
- CHANGES describes a master-build CI delay that is not represented by the only workflow file
- CHANGES still describes older version/theme states in places
- release notes resources still contain older `3.4-wip` era content even though the app version is now `4.1.2`

## 17. Practical guidance for future changes

1. Treat `HackerNewsItem` as the central compatibility constraint. Changing its parcelable fields affects recreation, nested item navigation, tests, widgets, and adapters.
2. Keep network-cache behavior in mind before replacing Retrofit/Rx plumbing. The app intentionally relies on cache-control rewriting and forced-cache calls.
3. Do not replace the database URI event bus piecemeal without auditing observers in item detail, lists, adapters, and favorite state.
4. Preserve dual blocking/Rx API access until sync is migrated. Sync depends on blocking calls and callback recursion.
5. Be conservative with `WebFragment`. Article, readability, PDF, offline archive, fullscreen, find-in-page, font controls, and lazy loading all converge there.
6. Verify release signing and CI together. Fixing only the workflow or only the Gradle signing block leaves the release path inconsistent.
7. Add uniqueness or cleanup semantics to Room before assuming saved/read state is singular.
8. Prefer small compatibility-preserving refactors over wholesale architectural replacement. The visible simplicity of the screens hides a large amount of state coordination.

## 18. Canonical references

- Product/project overview: [README.md](README.md)
- Fork chronology and feature ledger: [CHANGES_SINCE_FORK.md](CHANGES_SINCE_FORK.md)
- Contribution constraints: [CONTRIBUTING.md](CONTRIBUTING.md)
- Application manifest/integration surface: [AndroidManifest.xml](app/src/main/AndroidManifest.xml)
- Gradle module configuration: [app/build.gradle](app/build.gradle)
- CI workflow: [build.yml](.github/workflows/build.yml)
