# Material Hack — Changes Since Fork

Forked from [Materialistic](https://github.com/hidroh/materialistic) at commit `442253f7` (Spring cleaning #1471).

## Identity and Build

- Renamed app to **Material Hack**, applicationId changed to `io.github.mxmilkiib.materialistic`
- Full package migration from `io.github.hidroh.materialistic` to `io.github.mxmilkiib.materialistic` across all source files, XML, Gradle, and ProGuard
- Copyright headers updated: `Copyright (c) 2026 mxmilkiib` added as second line in all source and XML files
- Feedback endpoint updated to `mxmilkiib/material-hack` repo
- Bumped version to 3.4-wip, synced LATEST_RELEASE with versionCode
- Debug build installs alongside release (applicationIdSuffix `.debug`)
- Modernized build toolchain: compileSdk 34, targetSdk 34, Java 17, Kotlin support
- GitHub Actions CI workflow for debug/release APK builds and tagged releases
- Tagged CI decodes keystore secrets, builds debug/release APKs, uploads artifacts, and creates GitHub releases

## Theming

- **11 new themes** added to the theme picker (18 total):
  - Original: Light, Dark, Black, Sepia, Green, Solarized, Solarized Dark
  - New: **Violet**, **Ocean**, **Rose**, **Monokai**, **Nord**, **Crimson** (dark deep red), **Forest** (dark green), **Midnight** (dark deep blue), **Sand** (light warm desert), **Dracula** (dark purple-grey with pink accent), **Dark Orange**
- Theme icons reordered intuitively: light themes first, then dark themes
- Each theme includes alert dialog and bottom sheet dialog style overrides
- Violet theme: item page header uses `colorPrimaryDark` (deeper purple `#3A0066`) for visual depth
- Violet theme: `colorPrimary` deepened to `purple900` (#4A148C), `colorPrimaryDark` to `purple900b` (#3A0066)
- Violet theme: score column `colorCardHighlight` (`purple800`) shifted bluer to #6A1BB8
- Story list divider: `colorDivider` theme attribute added — `blackT50` (#80000000) for light themes, `grey900` (#212121) for dark themes
- RecyclerView backgrounds use `colorDivider` so 1dp item gap shows as a subtle darker line
- Theme swatch accent dot indicator for selected theme

## App Icon Customization

- 8 selectable app icons via Display settings: Orange (default), Purple, Green, Blue, Red, Teal, Pink, Indigo
- Adaptive icon XML files for each colour (API 26+), sharing the same foreground with different background colours
- 7 `<activity-alias>` entries in AndroidManifest, disabled by default
- `AppIconUtils` handles enabling/disabling aliases via `PackageManager`
- `PreferencesActivity.SettingsFragment` listens for preference changes and applies immediately

## Translations

- 29 language resource sets supported: English, Spanish, Chinese (Simplified), Portuguese, French, Swedish, German, Hindi, Arabic, Bengali, Indonesian, Urdu, Polish, Russian, Japanese, Turkish, Nigerian Pidgin, Egyptian Arabic, Western Punjabi, Tagalog, Tamil, Yue Chinese, Wu Chinese, Korean, Amharic, Jamaican, Latin, Gaelic, Scots
- Existing Spanish and Chinese (Simplified) translations updated with new theme names, app icon labels, compact mode preference, and plurals
- Indonesian resources use Android's legacy `in` qualifier and are included in packaged resource configurations
- 59 newer feature strings currently fall back to English in every non-English locale

## Typography

- Added fonts: Hack Nerd Font, Inter, JetBrains Mono, Fira Code, Terminus, Fixedsys
- Font weight preference: Regular, Bold, Italic, Bold Italic (applied via `Typeface.create()` for all custom fonts, and via CSS `font-weight`/`font-style` for readability view)
- Text size expanded from 5 to 7 steps: Tiny (15sp), Extra Small, Small, Medium, Large, Extra Large, Huge (26sp)

## Story List Layout

- Compact list mode preference (smaller title/subtitle fonts, symmetric tight padding)
- Compact title and subtitle font sizes independently configurable via spinner preferences (13-17sp and 10-14sp respectively)
- Score column width adjustable via seekbar (44-80dp, default 64dp)
- List divider toggle to show/hide the 1dp item gap line
- Card elevation adjustable via seekbar (0-8dp, default 2dp)
- Hot story threshold configurable: Auto (per section), Low (10+), Normal (100+), High (300+)
- List item divider set to 1dp with `colorDivider` background showing through as a darker line
- Score/rank column: full-height `colorCardHighlight` background anchored to parent top and `posted` bottom, centred gravity, no truncation
- Score column and background view anchored to `title.top`/`posted.bottom` via `alignTop`/`alignBottom` for reliable full-height coverage
- Title `marginTop` changed to `paddingTop` to eliminate dark gap above story content
- Flame (voted) icon constrained to 16dp x 16dp, centred vertically in ViewSwitcher with 2dp bottom margin for spacing
- Comment button and three-dots button raised 4dp via negative `marginTop`, moved closer together by reducing `button_more` padding to 2dp and `button_comment` `minWidth` to 0dp
- Comment button and three-dots button set to equal width (40dp) and equal height (aligned top/bottom via `alignTop`/`alignBottom`)
- Three-dots icon scale removed; replaced with 3dp top/bottom padding for visual sizing without scaling the view bounds
- Comment button gravity changed to `center` for centred icon+text alignment
- 2dp bottom padding on `posted` text for spacing at bottom of story boxes
- Transparent edge glow (overscroll effect)

## Drawer Menu

- App title in drawer header coloured HN orange (`@color/orange500`) with subtle black text shadow for contrast
- Drawer item text padding increased to 14dp top/bottom
- Lighter separator lines (`blackT6` — half opacity) between all menu items
- More sections flattened: Settings and Feedback repositioned
- Compact drawer items (wrap_content height)

## Item Page

- Item header background uses `colorPrimaryDark` for depth
- Header `paddingTop` increased to 8dp, `paddingBottom` reduced to 0dp
- Title `marginTop` +4dp for extra spacing above
- Meta container `marginTop` -2dp to reduce space below title
- Tighter header/comment padding
- Comment indentation width adjustable via seekbar (12-36dp, default 24dp)
- Article preview scrolling moved into a bounded nested-scrolling WebView, replacing the outer `NestedScrollView`/`wrap_content` measurement model that made long pages unreachable
- Fullscreen keeps the same WebView viewport and scroll ownership instead of switching between outer-container and internal scrolling

## About Page

- Build time and git commit shown in About
- Reworked layout: indented content, tighter spacing, manual bullet chars
- What's New content updated, "I LOVE IT" button removed
- mxmilkiib developer info

## Bug Fixes

- **Red border flash on tap**: root cause was `targetSdk 34` enabling Samsung content transitions using `colorAccent`; fixed by adding `windowContentTransitions=false` to all themes and replacing card `selectableItemBackground` with neutral ripple drawable
- **StrictMode penaltyFlashScreen**: removed red border flashes on thread violations in debug builds, replaced with `penaltyLog()`
- **Score column grey bar/grey line**: fixed by wrapping vote_switcher + score in LinearLayout filling full height with `colorCardHighlight`, aligning to parent top and `posted` bottom
- **Score column not filling full item height**: fixed by anchoring `score_column` and `background` to `alignParentTop`/`alignBottom` (posted) instead of unreliable `match_parent` in wrap_content parent
- **Dark gap above story content**: fixed by changing title `marginTop` to `paddingTop` so background and score column cover from the top edge
- **Thick gap between story items**: fixed by matching RecyclerView and CardView backgrounds, removing compat padding in flat mode via `BaseAppCardView` style
- **Card mode left border**: fixed by dynamically setting `cardUseCompatPadding` and resetting margins in `ListRecyclerViewAdapter` based on `cardViewEnabled`
- **Red ripple flash on DayNight themes**: added `colorControlHighlight` to `BaseAppTheme.DayNight.NoActionBar` and `android:colorControlHighlight` to all base themes
- **PDF viewer bridge**: fixed the WebMessagePort target origin, injection timing, empty-view fallback crash, and partial terminal chunk reads
- **PDF download cache**: fixed canonical cache-path validation, collision-prone basename-only cache keys, unsuccessful HTTP responses being saved as successful downloads, and partial files being reused
- **Followed PDF links**: PDF links followed inside articles download and render the linked document URL rather than the original story URL
- **Typed parcelable reads**: detail screens read items as `WebItem`, preserving saved `Favorite` parcels on Android 13+
- **Story card binding**: selection and card-mode booleans are passed in the order declared by the view holder
- **HN/Algolia cache rewrite**: response overrides now emit a valid raw `max-age=1800` cache-control value
- **New-story counting**: contiguous insertion batches count every inserted row
- **Story voting**: score and voted state change only after a successful vote response
- **Favorite export**: unfiltered exports include all saved stories instead of collapsing to an empty result
- **Comment indentation**: the dp preference is converted to pixels using the display density
- **Filtered story lists**: "show new only" mode uses an ordered positional projection, keeping row data, notifications, and swipe positions aligned
- **Favorite hydration state**: favorite invalidation is tracked separately from shell hydration so stale item responses cannot resurrect cleared favorite state
- **Room item IDs**: the version 5 migration deduplicates legacy rows newest-write-wins and unique item-ID indices make saved/read/readable insertion an item-level upsert

## Deprecated API Modernization

- **`setLayoutFrozen`** replaced with `suppressLayout` in `UserActivity` (API 31+)
- **`setBottomSheetCallback`** replaced with `addBottomSheetCallback` in `UserActivity` (API 28+)
- **`queryIntentActivities`** replaced with `PackageManager.ResolveInfoFlags.of(MATCH_DEFAULT_ONLY)` for API 33+ in `AppUtils` and `CustomTabsDelegate`
- **`resolveActivity`** centralized in `AppUtils.resolveActivity()` helper with API 33 `ResolveInfoFlags` guard; used in `AppUtils.openWebUrlExternal`, `AppUtils.share`, `WebFragment.offerExternalApp`, `CustomTabsDelegate.getDefaultBrowser`
- **`resolveService`** in `CustomTabsDelegate` gets same `ResolveInfoFlags` guard for API 33+
- **`getDefaultDisplay().getSize()` / `getMetrics()`** replaced with `WindowManager.getCurrentWindowMetrics()` for API 30+
- **`Html.fromHtml(String)`** updated to `Html.fromHtml(String, HtmlCompat.FROM_HTML_MODE_COMPACT)` for API 24+
- **`CONNECTIVITY_ACTION` BroadcastReceiver** (`ItemSyncWifiReceiver`) replaced with `ConnectivityManager.NetworkCallback` registered in `Application.onCreate`; manifest receiver declaration removed
- **`addJavascriptInterface`** for PDF viewer replaced with `WebViewAssetLoader` + `WebMessagePort`/`postMessage`; `PdfAndroidJavascriptBridge` class replaced with `PdfBridge` using JSON messages; `script.js` rewritten to use `MessageChannel` instead of synchronous JS bridge calls
- **HTML regex parsing** in `UserServicesClient` (`getInputValue`, `parseLoginError`) replaced with Jsoup CSS selectors and DOM traversal
- **`Vibrator.vibrate(long)`** replaced with `VibrationEffect` for API 26+ in `NavFloatingActionButton`
- **`SystemUiHelper`** updated with `WindowInsetsController` path for API 30+, legacy `SystemUiVisibility` kept for API 24-29
- **`LocalBroadcastManager`** for fullscreen toggling replaced with `FullscreenViewModel` + `LiveData`
- **`shouldInterceptRequest(WebView, String)`** deprecated override removed from `AdBlockWebViewClient` and `CacheableWebView`
- **`NetworkModule`** redundant `SocketFactory` field removed
- **`HttpUrl.parse()`** replaced with `HttpUrl.get()` in `UserServicesClient` (5 call sites)
- **ProGuard** config updated: `proguard-android-optimize.txt`, removed stale LeakCanary rules and outdated comment

## Architecture and Lifecycle

- **`StoryListViewModel`** added with `CompositeDisposable` + `onCleared()` for RxJava subscription lifecycle management
- **`FullscreenViewModel`** added with `LiveData<Boolean>` for fullscreen state observation
- **`ViewModelProvider`** used in `ListFragment` and `WebFragment` for lifecycle-aware state management

## Crash Fixes

- **`AdBlocker.init`**: `Observable.fromCallable(() -> loadFromAssets())` returned `Void` (null), forbidden by RxJava 3.x; `onErrorReturn(throwable -> null)` also returned null. Switched to `Completable.fromAction` since the operation is side-effect-only
- **`ReadabilityClient.fromNetwork`**: `onErrorReturn(throwable -> null)` returned null, forbidden by RxJava 3.x. Replaced with `onErrorResumeNext(throwable -> Observable.empty())`
- **`ReadabilityClient.fromCache`**: `Observable.just(mCache.getReadability(itemId))` where `getReadability` returns nullable `String?`. Added null check with `Observable.empty()` fallback
- **`ReadabilityClient` map operators**: `.map(... ? null : content)` produced null downstream. Changed to emit empty string instead
- **DI injection ordering in `ListFragment` and `FavoriteFragment`**: `BaseListFragment.onActivityCreated` sets `mCustomTabsDelegate` on the adapter, but injection ran after `super.onActivityCreated`, leaving it null. Moved injection before super call
- **DI injection ordering in `WebFragment` and `ItemFragment`**: `LazyLoadFragment.eagerLoad()` calls `load()` which uses injected fields (`mReadabilityClient`, `mItemManager`), but injection ran after `super.onActivityCreated`. Moved injection before super call
- **`ListRecyclerViewAdapter.onBindViewHolder`**: added null guard for `mCustomTabsDelegate` as defensive measure
- **`WebFragment.setFullscreen` ScrollView crash**: `FullscreenViewModel` LiveData initial value `false` triggered `setFullscreen(false)` before view was ready, causing `addView` to fail with "ScrollView can host only one direct child". Added early-return guard and parent check
- **`ItemActivity` nav callback NPE**: nav FAB callback dereferenced `mAdapter` before it was assigned in `bindData`. Added null guard
- **`ItemActivity` tab listener leak**: tab listener added in `bindData` was never removed, accumulating on item reloads. Now tracked and removed in `onDestroy`
- **`HackerNewsItem` Parcelable duplicate**: `favorite` field written and read twice in Parcel, wasting space. Removed duplicate
- **`BaseListFragment`/`ItemFragment` onDetach ordering**: called `super.onDetach()` before `unsubscribe()`, causing `getActivity()` to return null. Moved `super.onDetach()` to end
- **`AdBlocker.init` disposable**: tracked the returned `Disposable` instead of discarding it

## Rendering and Correctness (4.1.3)

- **WebView scrolling rework**: long article pages scroll correctly in normal preview and fullscreen modes
- **PDF pipeline fixes**: rendering and downloading reliability, including PDF links followed inside articles; the linked document URL is forwarded rather than the original story URL
- **Saved stories on Android 13+**: typed parcelable reads fixed so saved rows open correctly
- **API cache validity**: HN and Algolia cache-control rewriting now emits valid responses, improving offline reloads
- **Filtered list stability**: new-story rows keep their positions while rotating, refreshing, and swiping
- **Database dedupe migration**: schema v5 deduplicates saved, read, and readability entries, keeping the newest copy per item, and enforces unique item-ID indices
- **Indonesian packaging**: translations use the legacy `in` qualifier so they are actually packaged

## Redirect and Layout Fixes (4.1.4)

- **Redirecting links render**: exact-match visibility logic in the WebView reload workaround hid the view permanently for any redirecting URL (YouTube being the most common); replaced with an explicit reload-sequence state machine
- **DOM storage enabled**: standard hardening for JavaScript-heavy pages
- **Comment count wrap**: story-row comment buttons grow for four-digit counts instead of wrapping the final digit

## Offline Sync Consolidation (4.1.5)

- **JobScheduler-only architecture**: legacy sync-adapter framework, sync service, stub content provider, and `WebCacheService` removed; deferred-item drains use a reserved job ID within the same service
- **Serialized executor chain**: sync recursion runs synchronously on a single background thread, eliminating main-thread cache IO and spurious deferrals
- **Real cancellation**: in-flight Retrofit calls cancel and the executor shuts down on stop, rather than merely disabling future recursion
- **Notification permission**: requested at runtime when sync notifications are enabled on Android 13+
- **PDF chunk IO off the main thread**: `PdfBridge` handles messages on a serialized background executor

## Failure Semantics (4.1.5)

- **Story-list fetch failures surface as errors**: null propagates instead of collapsing to an empty list, so the error view appears rather than a misleading empty view
- **Hydration retry**: failed shell hydration resets revision so later binding passes retry instead of sticking at the in-flight marker

## Consent Rejection (4.1.5)

- **CMP host blocking**: major consent-platform domains (OneTrust, Cookiebot, Didomi and similar) load through the ad-block host path, so most vendor banners never render
- **Bounded rejection engine**: injected script clicks known vendor reject buttons, then a conservative exact-text heuristic limited to fixed/sticky containers; behind a default-on preference dependent on the internal browser

## Polls and Favorites Types (4.1.5)

- **Poll options display**: options merge into the thread ahead of comments with vote tallies; voting an option answers the poll; offline sync recurses into options
- **Saved item types**: schema v6 records whether favorites are stories, jobs, or polls, ending the everything-is-a-story masquerade

## Platform Integration (4.1.5)

- **Variant-aware integration**: authenticator permission, widget refresh action, and app-icon aliases resolve per build variant instead of hardcoding the release application ID

## Post-4.1.5

- **Cleartext article URLs upgraded to HTTPS**: pre-TLS-era story links no longer die with `ERR_CLEARTEXT_NOT_PERMITTED`; the upgrade lives in the `getUrl` accessor since single-item hydration hands the deserialized response to consumers without a populate pass
- **Vote behavior unified**: successful votes advance score and session voted state wherever the object model carries it, server rejections and missing credentials prompt login everywhere, already-voted items stop offering the action, and poll option tallies visibly increment
- **Backup and restore**: a new Backup settings section exports favorites, read history, and preferences to a versioned JSON document and merges it back on import, with existing local rows winning over older backup copies; account identity is excluded since credentials never leave the device

## Test Coverage

- New `HackerNewsClientTest` with Robolectric for story fetching and item parsing
- New `StoryListViewModelTest` for ViewModel lifecycle and LiveData observation
- New `NetworkModuleTest`, `PreferencesTest`, and `StoryRecyclerViewAdapterVoteTest` for cache-control values, density conversion, and vote-result mutation
- New PDF URL forwarding, filtered adapter position, favorite hydration, and Room migration regression coverage
- Story-list failure emission coverage in `StoryListViewModelTest`
- `UserServicesClientTest` additions for Jsoup-based `getInputValue` and `parseLoginError`
- 62 JVM tests passing across 13 test classes

## Dependencies Added

- `androidx.webkit:webkit:1.11.0` -- `WebViewAssetLoader` for secure asset serving
- `org.jsoup:jsoup:1.18.1` -- HTML parsing in `UserServicesClient`
- `net.dankito.readability4j:readability4j:1.0.8` -- local article readability extraction
- `androidx.lifecycle:lifecycle-viewmodel-ktx` and `lifecycle-livedata-ktx` -- ViewModel/LiveData
- `com.telefonica:nestedscrollwebview:0.1.6` -- bounded nested-scrolling WebView; 0.2.0 is source-identical but its Kotlin metadata requires a newer Kotlin compiler than this project uses
