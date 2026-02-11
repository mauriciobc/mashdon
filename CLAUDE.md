# CLAUDE.md - Moshidon Development Guide

## Project Overview

Moshidon is a fork of Megalodon, itself a fork of the official Mastodon Android client. It is a Material Design Mastodon client with an advanced algorithmic feed filtering system called **Feed Chef**. The project is a hybrid codebase: a Gradle-based Android app (Java 17) with supporting Python utility scripts for feed analysis and data processing.

## Repository Structure

```
mashdon/
├── mastodon/                  # Android application module (single-module Gradle project)
│   ├── src/
│   │   ├── main/java/org/joinmastodon/android/
│   │   │   ├── algorithm/     # Feed Chef algorithm engine (25 classes)
│   │   │   ├── api/           # Mastodon API client and request classes
│   │   │   ├── events/        # Otto event bus events
│   │   │   ├── fragments/     # UI Fragments (timelines, settings, compose, etc.)
│   │   │   ├── model/         # Data models (Status, Account, FeedRecipe, etc.)
│   │   │   ├── ui/            # Views, adapters, viewholders, drawables, tabs
│   │   │   ├── updater/       # App update mechanism
│   │   │   └── utils/         # Utility classes
│   │   ├── test/              # JUnit unit tests
│   │   └── androidTest/       # Espresso instrumented tests
│   ├── build.gradle           # Module build config (dependencies, SDK, signing, variants)
│   ├── proguard-rules.pro     # ProGuard/R8 rules
│   └── .editorconfig          # Code formatting rules
├── tools/                     # Python & Java tools for synonym/lexicon processing
│   ├── sentiment_lexicon_builder/  # Sentiment lexicon tooling
│   └── data/                  # OpenThesaurus and synonym data
├── data/                      # Sentiment analysis lexicons (VADER, AFINN)
├── *.py                       # ~31 Python utility scripts (dashboards, evaluators, analyzers)
├── .github/workflows/         # CI/CD (nightly builds, Codeberg mirror, Gradle wrapper validation)
├── build.gradle               # Root Gradle build file (AGP 8.13.1)
├── settings.gradle            # Gradle settings (root name: "Moshidon", includes :mastodon)
├── gradle.properties          # JVM args, AndroidX config, configuration caching
├── requirements.txt           # Python dependencies
└── config.json.example        # Python tools config template
```

## Build System

### Android (Gradle)

- **Gradle version:** 8.14.1 (wrapper), AGP 8.13.1
- **Java:** 17 (toolchain-enforced)
- **Target SDK:** 34 (Android 14), **Min SDK:** 23 (Android 6.0)
- **Single module:** `:mastodon`

### Build Commands

```bash
# Debug build
./gradlew assembleDebug

# Release build
./gradlew assembleRelease

# Nightly build (requires signing config)
./gradlew assembleNightly

# Run unit tests
./gradlew :mastodon:testDebugUnitTest

# Run instrumented tests (requires device/emulator)
./gradlew :mastodon:connectedDebugAndroidTest

# Clean build
./gradlew clean
```

### Build Variants

| Variant         | Suffix       | Notes                                   |
|-----------------|-------------|-----------------------------------------|
| `debug`         | `.debug`    | Debug symbols, separate app ID          |
| `release`       | —           | Minified, shrunk resources, ProGuard    |
| `nightly`       | `.nightly`  | Date-stamped, signed with nightly key   |
| `githubRelease` | `-github`   | Inherits from release                   |
| `playRelease`   | `-play`     | Google Play variant                     |
| `fdroidRelease` | —           | F-Droid variant with VCS info           |

### Signing

Nightly builds read signing credentials from environment variables or `local.properties`:
- `SIGNING_KEY_ALIAS`
- `SIGNING_KEY_PASSWORD`
- `SIGNING_STORE_PASSWORD`

Never commit `*.jks`, `*.keystore`, or `local.properties`.

## Testing

### Unit Tests (JUnit 4)

Location: `mastodon/src/test/java/org/joinmastodon/android/`

Test classes cover the Feed Chef algorithm system:
- `FeedEngineTest`, `FeedEngineConcurrencyTest`, `FeedEngineFilterTest`, `FeedEngineSortingTest`
- `SimpleSentimentAnalyzerTest`, `TFIDFCalculatorTest`, `TrendAnalyzerTest`
- `PostSimilarityCalculatorTest`, `KMeansClusteringTest`, `RelevanceComparatorTest`
- `CoOccurrenceAnalyzerTest`, `FeedChefUtilsTest`, `FeedChefMathTest`
- `MastodonAPIControllerTest`
- `FeedChefIsolationTest`

Run with: `./gradlew :mastodon:testDebugUnitTest`

Configuration note: `unitTests.returnDefaultValues = true` is set in `build.gradle`, so Android framework methods return defaults (0, null, false) in unit tests.

### Instrumented Tests (Espresso)

Location: `mastodon/src/androidTest/java/org/joinmastodon/android/`

- `GlobalUserPreferencesTest`
- `SimpleSentimentAnalyzerTest`, `SynonymDatabaseTest`
- `ThreadFragmentTest`
- `UiUtilsTest`

Run with: `./gradlew :mastodon:connectedDebugAndroidTest`

## Architecture

### Feed Chef Algorithm System (Three-Stage Pipeline)

The core differentiator of Moshidon is the Feed Chef, using a culinary metaphor:

1. **PANTRY** — Fetch stage: collects posts from the Mastodon API
2. **DIET** — Filter stage: applies boolean filters to include/exclude posts
3. **KITCHEN** — Rank & sort stage: scores posts and applies diversification

Key classes in `algorithm/`:
- `FeedEngine` (interface) / `FeedEngineImpl` — Main orchestrator
- `SimpleSentimentAnalyzer` — VADER-based sentiment scoring
- `TFIDFCalculator` — Term-frequency/inverse-document-frequency analysis
- `TrendAnalyzer` — Trending content detection
- `PostSimilarityCalculator` — Post similarity metrics with `SimilarityCache` (LRU)
- `KMeansClustering` / `ClusterSelector` — Topic clustering
- `SemanticSearchEngine` / `QueryExpander` / `SynonymDatabase` — Semantic search with multilingual synonyms
- `NetworkReachCalculator` / `NetworkReachCache` — Feed reach metrics
- `DecisionLog` / `FeedDecisionLogger` — Decision logging for debugging
- `LocalPostRepository` — Local post caching
- `RelevanceComparator` — Score-based comparison

### App Architecture Patterns

- **Fragment-based UI** with Android Fragments for all screens
- **Otto event bus** for inter-component communication (`events/` package)
- **Parceler** for Parcelable model serialization
- **Gson** for JSON serialization/deserialization
- **OkHttp** for HTTP networking
- **SharedPreferences** via `GlobalUserPreferences` for app-wide settings
- **In-memory LRU caches** for similarity scores and network reach metrics

### Data Models

Located in `model/`. Key models: `Status`, `Account`, `FeedRecipe`, `Notification`, `Filter`, `Hashtag`, `Attachment`, `Card`, `Announcement`. Models are Parceler-annotated and Gson-serialized.

## Code Style & Conventions

### Formatting (enforced via `.editorconfig`)

- **Indentation:** Tabs, 4-space width
- **Charset:** UTF-8
- **Line endings:** LF
- **Max line length:** 300 characters
- **Brace style:** End of line (K&R style)
- **No spaces** around most operators (assignment, arithmetic, bitwise, relational, lambda arrow)
- **Spaces** around logical operators (`&&`, `||`)
- **Import order:** `android.**`, `com.**`, `junit.**`, `net.**`, `org.**`, `java.**`, `javax.**`, wildcard, static
- **No wildcard imports** (`class_count_to_use_import_on_demand = 99`)

### Java Conventions

- Java 17 language features enabled via `coreLibraryDesugaring`
- Class annotations on separate lines
- Method annotations on separate lines
- Field annotations on separate lines
- Test classes named with `Test` suffix
- Implementation classes named with `Impl` suffix
- No final locals or parameters by default

## CI/CD

### GitHub Actions Workflows

1. **`nightly-builds.yml`** — Builds nightly APK on push to `master`:
   - JDK 17 (Corretto), Gradle caching
   - Decodes keystore from secrets, signs nightly APK
   - Uploads `moshidon-nightly.apk` artifact

2. **`mirror-to-codeberg.yml`** — Mirrors repo to Codeberg

3. **`validate-gradle-wrapper.yml`** — Validates Gradle wrapper integrity

## Python Utility Scripts

~31 Python scripts in the project root provide operational support. Install dependencies with:

```bash
pip install -r requirements.txt
```

Key scripts:
- `mastodon_api_client.py` — Mastodon API wrapper
- `config_loader.py` — Loads `config.json` configuration
- `dashboard.py` / `dashboard_cli.py` — Feed quality dashboards
- `evaluate_feed_quality.py` / `evaluate_recipes.py` — Recipe evaluation
- `decisions_analyzer.py` — Analyzes Feed Chef decision logs
- `push_recipes.py` / `read_recipes.py` — Recipe import/export
- `decode_recipe_link.py` — Decodes shared recipe links

Configuration: Copy `config.json.example` to `config.json` and fill in your Mastodon instance URL and access token.

## Key Files Reference

| File | Purpose |
|------|---------|
| `mastodon/build.gradle` | App dependencies, SDK versions, build variants, signing |
| `mastodon/.editorconfig` | Code formatting rules |
| `mastodon/proguard-rules.pro` | ProGuard/R8 keep rules |
| `gradle.properties` | JVM args, AndroidX, configuration cache |
| `settings.gradle` | Module structure, repository config |
| `requirements.txt` | Python dependencies |
| `config.json.example` | Python tools configuration template |
| `data/vader_lexicon.txt` | VADER sentiment lexicon |
| `data/afinn_lexicon.txt` | AFINN sentiment lexicon |

## Common Tasks

### Adding a new algorithm component

1. Create the class in `mastodon/src/main/java/org/joinmastodon/android/algorithm/`
2. Integrate it with `FeedEngineImpl` (the main orchestrator)
3. Add unit tests in `mastodon/src/test/java/org/joinmastodon/android/algorithm/`
4. Run `./gradlew :mastodon:testDebugUnitTest` to verify

### Adding a new API endpoint

1. Create a request class in the appropriate `api/requests/` subdirectory
2. Follow the `MastodonAPIRequest` base class pattern
3. Add Gson annotations for serialization
4. Add a test in `mastodon/src/test/java/org/joinmastodon/android/api/`

### Adding a new Fragment/screen

1. Create a Fragment class in `fragments/`
2. Add navigation from existing screens via event bus or direct fragment transactions
3. Add instrumented tests in `mastodon/src/androidTest/`

## Things to Avoid

- Do not commit `local.properties`, `*.jks`, `*.keystore`, or `config.json`
- Do not add wildcard imports — the `.editorconfig` sets import-on-demand threshold to 99
- Do not use spaces around assignment/arithmetic operators — the project convention uses no spaces for these
- Do not introduce new external dependencies without considering the min SDK (23) and ProGuard compatibility
- Do not remove ProGuard keep rules for model or API classes — they are required for Gson serialization
- Do not modify `gradle-wrapper.properties` without running the wrapper validation workflow
