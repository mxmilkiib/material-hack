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

