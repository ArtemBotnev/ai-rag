# Chunking Comparison

- Source root: `/home/artem/IdeaProjects/OpenAiRAG/source/nowinandroid-main`
- SQLite index: `/home/artem/IdeaProjects/OpenAiRAG/artifacts/rag-index.sqlite`

## Strategy Summary

| Strategy | Documents | Files | Chunks | Avg tokens | Median tokens | Min | Max | <500 | 500-1000 | >1000 | Avg chars | Chunks/file |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| FIXED_SIZE | 119 | 119 | 165 | 798.0 | 800 | 504 | 1489 | 0 | 148 | 17 | 4338.3 | 1.39 |
| STRUCTURE_AWARE | 119 | 119 | 144 | 618.8 | 607 | 28 | 1426 | 53 | 76 | 15 | 3439.2 | 1.21 |
| PARAGRAPH_AWARE | 119 | 119 | 163 | 795.4 | 789 | 154 | 1437 | 6 | 127 | 30 | 4228.9 | 1.37 |

## Timings

| Stage | Duration ms |
| --- | ---: |
| Document loading | 709 |
| Fixed chunking | 138 |
| Fixed embeddings | 334709 |
| Structure chunking | 230 |
| Structure embeddings | 228803 |
| Paragraph chunking | 87 |
| Paragraph embeddings | 325066 |
| SQLite write | 298 |
| Query embeddings | 626 |
| Report write | 36 |
| Total | 890791 |

## Retrieval Samples

### How does Now in Android describe its architecture layers?

**fixed-size**

- `docs/ArchitectureLearningJourney.md` / `full-document` / score=0.9842
  - # Architecture Learning Journey In this learning journey you will learn about the Now in Android app architecture: its layers, key classes and the interactions between them. ## Goa
- `AGENT.md` / `full-document` / score=0.9799
  - # Now in Android Project Now in Android is a native Android mobile application written in Kotlin. It provides regular news about Android development. Users can choose to follow top
- `AGENTS.md` / `full-document` / score=0.9799
  - # Now in Android Project Now in Android is a native Android mobile application written in Kotlin. It provides regular news about Android development. Users can choose to follow top

**structure-aware**

- `docs/ArchitectureLearningJourney.md` / `Architecture Learning Journey` / score=0.9856
  - # Architecture Learning Journey In this learning journey you will learn about the Now in Android app architecture: its layers, key classes and the interactions between them. # Goal
- `AGENT.md` / `Now in Android Project` / score=0.9804
  - # Now in Android Project Now in Android is a native Android mobile application written in Kotlin. It provides regular news about Android development. Users can choose to follow top
- `AGENTS.md` / `Now in Android Project` / score=0.9804
  - # Now in Android Project Now in Android is a native Android mobile application written in Kotlin. It provides regular news about Android development. Users can choose to follow top

**paragraph-aware**

- `docs/ArchitectureLearningJourney.md` / `Architecture Learning Journey` / score=0.9841
  - # Architecture Learning Journey # Architecture Learning Journey In this learning journey you will learn about the Now in Android app architecture: its layers, key classes and the i
- `AGENT.md` / `Now in Android Project` / score=0.9802
  - # Now in Android Project # Now in Android Project Now in Android is a native Android mobile application written in Kotlin. It provides regular news about Android development. Users
- `AGENTS.md` / `Now in Android Project` / score=0.9802
  - # Now in Android Project # Now in Android Project Now in Android is a native Android mobile application written in Kotlin. It provides regular news about Android development. Users

### How are build variants and flavors used in the app?

**fixed-size**

- `README.md` / `full-document` / score=0.9782
  - detail in the [architecture learning journey](docs/ArchitectureLearningJourney.md). # Modularization The **Now in Android** app has been fully modularized and you can find the deta
- `docs/ArchitectureLearningJourney.md` / `full-document` / score=0.9759
  - # Architecture Learning Journey In this learning journey you will learn about the Now in Android app architecture: its layers, key classes and the interactions between them. ## Goa
- `docs/ModularizationLearningJourney.md` / `full-document` / score=0.9759
  - ViewModels which read data from other modules.<br> Examples include:<br> <ul> <li><a href="https://github.com/android/nowinandroid/tree/main/feature/topic/impl"><code>feature:topic

**structure-aware**

- `README.md` / `Testing` / score=0.9783
  - app should be loaded from. The `demo` flavor uses static local data to allow immediate building and exploring of the UI. The `prod` flavor makes real network calls to a backend ser
- `docs/ArchitectureLearningJourney.md` / `Example: Displaying news on the For You screen` / score=0.9779
  - # Example: Displaying news on the For You screen When the app is first run it will attempt to load a list of news resources from a remote server (when the `prod` build flavor is se
- `docs/ModularizationLearningJourney.md` / `Examples` / score=0.9769
  - # Examples <table> <tr> <td><strong>Name</strong> </td> <td><strong>Responsibilities</strong> </td> <td><strong>Key classes and good examples</strong> </td> </tr> <tr> <td><code>ap

**paragraph-aware**

- `README.md` / `paragraph-26` / score=0.9780
  - has been fully modularized and you can find the detailed guidance and description of the modularization strategy used in [modularization learning journey](docs/ModularizationLearni
- `docs/ModularizationLearningJourney.md` / `paragraph-17` / score=0.9777
  - `TopLevelDestination`. The `app` module depends on all `feature` modules and required `core` modules. ### Feature modules These are feature-specific modules that handle a single re
- `docs/ArchitectureLearningJourney.md` / `Architecture Learning Journey` / score=0.9764
  - # Architecture Learning Journey # Architecture Learning Journey In this learning journey you will learn about the Now in Android app architecture: its layers, key classes and the i

### What does the project say about WorkManager sync?

**fixed-size**

- `docs/ArchitectureLearningJourney.md` / `full-document` / score=0.9776
  - > <tr> <td>2 </td> <td>The <code>ForYouViewModel</code> calls <code>GetUserNewsResourcesUseCase</code> to obtain a stream of news resources with their bookmarked/saved state. No it
- `docs/ArchitectureLearningJourney.md` / `full-document` / score=0.9763
  - /room">Room/SQLite</a> </td> <td>Persistent relational data associated with Topics </td> </tr> <tr> <td>NiaPreferencesDataSource </td> <td><a href="https://developer.android.com/to
- `docs/ArchitectureLearningJourney.md` / `full-document` / score=0.9752
  - on For You screen** The feed (a list) of news resources on the For You screen is modeled using `NewsFeedUiState`. This is a sealed interface which creates a hierarchy of two possib

**structure-aware**

- `docs/ArchitectureLearningJourney.md` / `Example: Displaying news on the For You screen` / score=0.9793
  - </code> receives the network response from the remote server. </td> <td><code>RetrofitNiaNetwork.getNewsResources</code> </td> </tr> <tr> <td>8 </td> <td><code>OfflineFirstNewsRepo
- `sync/work/src/main/kotlin/com/google/samples/apps/nowinandroid/sync/workers/SyncWorker.kt` / `SyncWorker` / score=0.9792
  - internal class SyncWorker @AssistedInject constructor( @Assisted private val appContext: Context, @Assisted workerParams: WorkerParameters, private val niaPreferences: NiaPreferenc
- `docs/ArchitectureLearningJourney.md` / `UI Layer` / score=0.9785
  - received by any listening clients. This approach ensures that the read and write concerns of the app are separate and do not interfere with each other. In the case of errors during

**paragraph-aware**

- `sync/work/src/main/kotlin/com/google/samples/apps/nowinandroid/sync/workers/SyncWorker.kt` / `SyncWorker.kt` / score=0.9819
  - # SyncWorker.kt /* * Copyright 2022 The Android Open Source Project * * Licensed under the Apache License, Version 2.0 (the "License"); * you may not use this file except in compli
- `docs/ArchitectureLearningJourney.md` / `paragraph-18` / score=0.9816
  - <table> <tr> <td><strong>Step</strong> </td> <td><strong>Description</strong> </td> <td><strong>Code </strong> </td> </tr> <tr> <td>1 </td> <td>On app startup, a <a href="https://d
- `core/data/src/main/kotlin/com/google/samples/apps/nowinandroid/core/data/SyncUtilities.kt` / `SyncUtilities.kt` / score=0.9809
  - # SyncUtilities.kt /* * Copyright 2022 The Android Open Source Project * * Licensed under the Apache License, Version 2.0 (the "License"); * you may not use this file except in com

### How are screenshot tests described in the documentation?

**fixed-size**

- `README.md` / `full-document` / score=0.9814
  - in Android has [screenshot tests](https://github.com/android/nowinandroid/blob/main/app/src/testDemo/kotlin/com/google/samples/apps/nowinandroid/ui/NiaAppScreenSizesScreenshotTests
- `docs/ArchitectureLearningJourney.md` / `full-document` / score=0.9740
  - on For You screen** The feed (a list) of news resources on the For You screen is modeled using `NewsFeedUiState`. This is a sealed interface which creates a hierarchy of two possib
- `core/designsystem/src/main/kotlin/com/google/samples/apps/nowinandroid/core/designsystem/component/scrollbar/ScrollbarExt.kt` / `full-document` / score=0.9696
  - = 0) return@snapshotFlow null val visibleItemsInfo = layoutInfo.visibleItemsInfo if (visibleItemsInfo.isEmpty()) return@snapshotFlow null val firstIndex = min( a = interpolateFirst

**structure-aware**

- `README.md` / `Testing` / score=0.9733
  - app should be loaded from. The `demo` flavor uses static local data to allow immediate building and exploring of the UI. The `prod` flavor makes real network calls to a backend ser
- `benchmarks/src/main/kotlin/com/google/samples/apps/nowinandroid/interests/ScrollTopicListPowerMetricsBenchmark.kt` / `ScrollTopicListPowerMetricsBenchmark` / score=0.9731
  - class ScrollTopicListPowerMetricsBenchmark { @get:Rule val benchmarkRule = MacrobenchmarkRule() private val categories = PowerCategory.entries .associateWith { PowerCategoryDisplay
- `benchmarks/src/main/kotlin/com/google/samples/apps/nowinandroid/startup/StartupBenchmark.kt` / `StartupBenchmark` / score=0.9730
  - class StartupBenchmark { @get:Rule val benchmarkRule = MacrobenchmarkRule() @Test fun startupWithoutPreCompilation() = startup(CompilationMode.None()) @Test fun startupWithPartialC

**paragraph-aware**

- `README.md` / `paragraph-44` / score=0.9819
  - . - `recordRoborazziDemoDebug` record new "known correct" screenshots. Use this command when you have made changes to the UI and manually verified that they are rendered correctly.
- `feature/foryou/impl/src/main/kotlin/com/google/samples/apps/nowinandroid/feature/foryou/impl/ForYouScreen.kt` / `paragraph-14` / score=0.9744
  - of the for you screen. * Depending on the [onboardingUiState], this might emit no items. * */ private fun LazyStaggeredGridScope.onboarding( onboardingUiState: OnboardingUiState, o
- `core/testing/src/main/kotlin/com/google/samples/apps/nowinandroid/core/testing/data/TopicsTestData.kt` / `TopicsTestData.kt` / score=0.9743
  - # TopicsTestData.kt /* * Copyright 2022 The Android Open Source Project * * Licensed under the Apache License, Version 2.0 (the "License"); * you may not use this file except in co

