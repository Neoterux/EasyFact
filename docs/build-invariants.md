# Build invariants

Every gate the build enforces, the command that runs it, where its logic lives,
and, because a green build is easy to over-read, what it cannot see.

Read this before you try to work around a failing gate, and before you treat a
passing one as stronger evidence than it is. Every enforcement in this project
is a static analysis of declared inputs: a dependency graph, a merged manifest,
rule files, class-file constants, an artifact's byte count. Each gate is exactly
as strong as what it can see, and the "cannot see" part of each section below is
as much a part of the gate as its failure message.

## How the gates run

| Entry point | What it runs | When |
| --- | --- | --- |
| `./gradlew check` | the per-commit gates (everything except the release-artifact gates) | every push and pull request, and locally before you commit |
| `./gradlew verifyRelease` | the release-artifact gates: `checkReleaseSize`, `verifyKeepRules`, `verifyReleaseUrlHosts` | every push and pull request, and locally before a release |
| `./gradlew :app:verifyDeviceMatrix` | the device matrix: every instrumented test of `:app` (the golden-byte signing and parser-hardening tests, the sequence allocator, the vault and its Keystore keys, the PKCS#12 classifier, the logcat privacy scan, the band on every screen and the Compose component suites) on API 31, 34 and 37 emulators, and the check that every device really ran | locally, when signing, certificate loading or classification, the vault, the Room database, the screens, the signer's inputs, the response codec's parser setup or `ResponseGuard` change; not in CI yet |

The first two are run by `.github/workflows/check.yml`. The release gates are off
`check` on purpose: they force a full release build and an App Bundle, which is
too slow for the edit loop.

`verifyDeviceMatrix` is the second named exception to "every gate attaches to
`check`" (an owner decision; the first is `verifyRelease`). Three
emulators cost minutes and gigabytes of system images, and the workflow has never
run, so adding them there would put an unproven job in front of an unproven
workflow. The price of the exception is that a gate off `check` can be forgotten:
run it whenever `:core:invoicing` signing code, `:core:testing`'s certificate minting,
the PKCS#12 handling, the certificate vault or its Keystore keys, the Room schema or the sequence allocator, a screen's
semantics, or the SRI response codec's parser setup or `ResponseGuard` changes. A CI job for it, triggered manually, is the intended
next step once the base workflow has run once. See section 14 below.

The whole build runs with the Gradle configuration cache enabled and
`--configuration-cache-problems=fail` (`gradle.properties`, AGENTS.md section
10). A configuration-cache break is invisible to a single run, because the first
run simply stores a new entry, so the workflow runs `check` twice and fails if
the second run's output lacks `Configuration cache entry reused`. If a change
breaks the cache, fix the cause. Do not disable the cache.

The Gradle build needs a JDK 25: `gradle/gradle-daemon-jvm.properties` pins
`toolchainVersion=25`. The CI workflow installs Temurin 25 for that reason.
Compilation of the JVM modules is pinned separately to the JDK 17 API level
(next section), so the daemon JDK and the API level are different things.

Status when this page was first written (2026-10-26): the
workflow had never run on GitHub Actions. Every command in it was run locally,
but the workflow file itself is unexercised until its first push, and that first
run is also the first measurement of the release-size tolerance on a machine other
than the one that recorded the baseline (section 6).

This page was last re-read, section by section, against the `build-logic`
sources whose content digest is `e4c2e21c2039`. To check whether it is still
current, run:

```bash
find build-logic/src build-logic/build.gradle.kts build-logic/settings.gradle.kts -type f \( -name '*.kt' -o -name '*.kts' \) -print | LC_ALL=C sort | xargs shasum -a 256 | shasum -a 256 | cut -c1-12
```

If that prints a different value, a gate has changed since the page was read and
the page has not been read against the current gates. The command reads the
files in the working tree, so the answer does not depend on what has been
committed. The statements in section 5 about what the keep-rule gate misses were
measured at `93effbe`; the keep-rule gate's files are unchanged between that
commit and the sources this page was re-read against, so the measurements still
apply. They are measurements, not claims inherited from elsewhere.

Every gate has the same shape, which is also the rule for adding one (see
"Canary drills" below): a pure Kotlin policy in the included `build-logic`
build, unit-tested against synthetic inputs including a failing one, wrapped by a
thin Gradle task that declares its inputs.

## 1. JDK 17 API pin

**What it enforces.** `:core:invoicing` and `:core:testing` can only use the
JDK 17 API surface. A call to a newer JDK API is a compile error.

**Command.** `./gradlew :core:invoicing:compileKotlin` (reached by `check`).

**Where the logic lives.** `core/invoicing/build.gradle.kts` and
`core/testing/build.gradle.kts`: `options.release = 17` for Java and
`-Xjdk-release=17` for Kotlin. There is deliberately no Java toolchain; the
daemon runs on JDK 25 and the compilers are told to behave as JDK 17.

**What it cannot see.** The JDK 17 API is a superset of what Android API 31
offers, so this pin does not prove a call exists on the device; the Animal Sniffer
gate below covers that. It checks compile-time API surface only, so it says
nothing about runtime behaviour differences between ART and the JDK. Test source
is compiled at the same API level but runs on the JVM only, so a passing test
proves nothing about the device.

## 2. Portability boundary scanner: `verifyPortableBoundary`

**What it enforces.** The compiled main output of `:core:invoicing` and
`:core:testing` references none of `javax/xml/crypto/`, `javax/xml/stream/`,
`org/xmlpull/`, `android/`, `androidx/`, `dalvik/`, `libcore/`: not in a type
descriptor, not as a class name, and not as a `Class.forName`-style string
literal. The XML-DSig and StAX APIs are in the JDK and absent from Android, so
they may be used in test source as a verification oracle and never in main code
(AGENTS.md section 4).

The match is a regular-expression search over the class file's constant-pool
UTF-8 text, not a parse of descriptors. A forbidden prefix is matched as a
standalone name, as a descriptor type that follows another descriptor token (a
parameter after a primitive code, `[`, `(` or the `;` of a preceding type), and
in its dotted form for reflection strings. The second shape exists because the
first alone missed a forbidden type that followed a primitive in a method
descriptor.

The gate also fails, before any verdict, when its scan could not have meant
anything: when it visited zero class files, or when the forbidden-package list is
empty. In either case "no violations found" would mean nothing was looked at, so
the task reports it as a scan that did not happen, separately from a boundary
breach.

**Command.** `./gradlew :core:invoicing:verifyPortableBoundary
:core:testing:verifyPortableBoundary` (reached by `check`).

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/ClassFileScan.kt`
(pure constant-pool scan, no Gradle types), `VerifyPortableBoundaryTask.kt`,
`JvmBoundaryPlugin.kt`; failing fixtures in
`build-logic/src/test/kotlin/easyfact/ClassFileScanTest.kt`.

**What it cannot see.** It is a blocklist. It names the packages the boundary
rule lists and cannot know which other JDK APIs Android API 31 lacks; that is
the next gate's job. It reads only each module's own main output, never a
dependency jar, so it relies on the dependency policy (section 8) keeping those
modules to the Kotlin standard library. It cannot see a class name assembled at
runtime, and it cannot see test source, by design. Those two preconditions guard
against a mis-wired input, not against a wrong one: a scan that visits one
unrelated class file passes them. The failing fixtures pin the precondition
function itself; the task's wiring around it has no fixture of its own.

## 3. Android API 31 membership: `animalsnifferMain`

**What it enforces.** Every JDK API that main-source bytecode references exists
in the Android API 31 signature, so a JDK 17 API that Android lacks (for example
`java.util.HexFormat`) fails the build even though the JDK 17 pin compiles it.

**Command.** `./gradlew :core:invoicing:animalsnifferMain
:core:testing:animalsnifferMain` (reached by `check`).

**Where the logic lives.** The `ru.vyarus.animalsniffer` plugin and the
`net.sf.androidscents.signature:android-api-level-31` signature artifact, both
declared only in `gradle/libs.versions.toml` and used at build time only, wired
in each JVM module's `build.gradle.kts`. The check is restricted to the main
source set through the extension's `sourceSets` property, so the oracle stays
legal in test source. `animalsnifferTest` exists but is deliberately not on
`check`; running it by hand fails on the oracle, which is the proof that the
restriction is doing its job.

**What it cannot see.** Animal Sniffer resolves class and method references only.
It does not see reflection string literals (the scanner in section 2 covers
those, as a blocklist), and it does not see behavioural differences between
Conscrypt and the JDK security providers, which is exactly where a signing
implementation can differ between a JVM test and a device. Its API 31 signature
data has never been diffed against a real API 31 `android.jar`; the artifact's
provenance is a published third-party build. The on-device golden-byte signature
test on API 31, planned for the signing phase, is the runtime backstop and must
not be dropped on the strength of this gate.

## 4. Release minify and resource-shrink assertion

**What it enforces.** The release variant must have code minification and
resource shrinking on. The build fails at configuration time if either is off.

**Command.** Any Gradle invocation that configures `:app`, for example
`./gradlew :app:assembleRelease`. There is no separate task: the assertion is a
configuration-time failure.

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/AppGatesPlugin.kt`
reads `isMinifyEnabled` and `shrinkResources` from the release variant rather
than trusting that the DSL block was applied. `app/build.gradle.kts` carries the
written answer to why the optimization-scoping entry from the project skeleton
was removed (it left app code and libraries unshrunk, measured).

**What it cannot see.** It reads the two flags. It cannot see whether R8 actually
removed anything, which keep rules widen what is kept, or whether R8 full mode is
in effect. The app has no classes of its own yet, so `mapping.txt` lists no
application class today; the property was observed once with a temporary probe
class that was then reverted, not by an assertion that remains in the build.

## 5. Keep-rule hygiene: `verifyKeepRules`

**What it enforces.** Every project-owned keep rule has a `# Reason:` comment in
the comment block directly above the line it begins on, and none is blanket. The
task also fails if its input collection is empty, so a mis-wired glob cannot
certify nothing.

The file is read as one token stream, the way R8 reads a configuration, not line
by line: comments and newlines are both whitespace, a `#` opens a comment only at
the start of a token, a `{` moves the brace depth only for a directive that can
take a class specification, and a rule begins at any depth-0 token that starts
with `-` or `@`. The two qualifications are not pedantry: `-printmapping out#x.txt`
and `-printmapping out{x.txt` are both legal R8, and each used to hide every rule
that followed it on the line.

What is refused:

- `-dontshrink`, `-dontoptimize`, `-dontobfuscate` and `-ignorewarnings`, outright.
- `-dontwarn` when any of its comma-separated arguments is exactly `*` or `**`.
- A keep-family directive (`-keep`, `-keepclassmembers`,
  `-keepclasseswithmembers`, `-keepnames`, `-keepclassmembernames`,
  `-keepclasseswithmembernames`, with or without comma-separated modifiers) when
  the token immediately after its class-type keyword is exactly `*` or `**`. The
  class-type keywords are `class`, `interface`, `enum`, `@interface` and the
  negated `!class`, `!interface` and `!enum`.
- `-include` and `-basedirectory`, and ProGuard's `@file` shorthand wherever a
  rule can begin: they apply rules from a file this gate never reads.

The keep-family refusal has one exemption: a rule that carries an annotation
filter naming an annotation outright. An annotation filter scopes the rule to
classes carrying that annotation, so `-keep @androidx.annotation.Keep class *`
is narrow by intent and passes. "Outright" is the part a reader will otherwise
guess wrong. The filter must contain no `*` and no `?`, so `-keep @** class * {*;}`
and `-keep @* class * {*;}` match every annotation, narrow nothing, and are
refused. `@interface` is the class-type keyword for an annotation declaration
rather than a filter at all, so `-keep @interface * {*;}` is refused too. A
partially wildcarded filter such as `@com.example.**` does narrow and is
nevertheless refused. That asymmetry is deliberate: a false failure is loud and is
answered by naming the annotation, while a false pass ships in silence.

**Command.** `./gradlew :app:verifyKeepRules` (reached by both `check` and
`verifyRelease`).

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/KeepRuleLint.kt`,
`VerifyKeepRulesTask.kt`; failing fixtures in `KeepRuleLintTest.kt`. It reads
`app/src/<variant>/keepRules/<name>.keep` only.

**What it cannot see.** Two limits sit inside the gate's own scope. Both were
observed by running the lint at the `build-logic` commit recorded in the opening
section of this page, with a positive control (`-keep class * { *; }`, which is
refused) so that "no violation" could not mean a mis-wired probe. The list is
tied to that commit and has changed before: the rewrite of the annotation-filter
exemption moved `-keep @** class * {*;}` from passing to refused, which is why
this page records a commit hash rather than a date.

- *Blanket spellings that pass.* `-keep class*{*;}` (no whitespace, so `class*`
  is one token and never matches a class-type keyword); `-keep class !a.B,* {*;}`
  (the token after the keyword is a negated-list argument, not a bare pattern);
  and `-keep !@interface * { *; }` (the keyword list carries `!class`,
  `!interface` and `!enum` but no negated form of the annotation keyword, so no
  class-type keyword is found and the bare pattern after it is never reached).
  The notion of "blanket" is shallow: it is a bare-token comparison, not an
  evaluation of what the pattern matches. Whether to harden it is an open
  decision, not a settled one, so a green `verifyKeepRules` is not proof that no
  blanket keep ships.
- *A false positive.* `-keep public @Anno class X` is reported as rule-file
  indirection, because a modifier between the directive and the `@` breaks the
  annotation-filter exemption and the `@` is read as an include shorthand. It
  fails closed: it is a spurious failure, never a silent pass. Reordering to
  `-keep @Anno public class X` avoids it.

Beyond the gate's own scope, it covers only the keep rules this project writes.
AGP's own default rules and every AAR's consumer rules are merged into
`app/build/outputs/mapping/release/configuration.txt`, each section labelled with
its source, so a library that starts contributing a blanket rule is attributable
by hand but is not failed automatically. AGP's R8 configuration analysis report
is a review aid and is deliberately not wired to any gate.

## 6. Release size: `checkReleaseSize`

**What it enforces.** The release APK and the App Bundle may not exceed the
committed baseline in `app/size-baseline.properties` plus a fixed tolerance of
1024 bytes. Sizes come from AGP's own `SingleArtifact.APK` and
`SingleArtifact.BUNDLE`, and the task prints a `MEASURED apk.bytes=...` line on
every run. A measurement is rejected before it is compared when the release APK
listing names no APK, or when any named artifact is missing or measures zero
bytes, so a build that produced nothing fails as a measurement failure instead of
passing as a very small release. The check and `recordReleaseSizeBaseline` share
that measurement, so a broken build can neither satisfy the gate nor be written
into the baseline.

**Command.** `./gradlew :app:checkReleaseSize` (reached by `verifyRelease`, not
by `check`). To move the baseline see "Raising the size baseline" below;
`recordReleaseSizeBaseline` is the only sanctioned way.

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/SizeBaseline.kt`,
`CheckReleaseSizeTask.kt`, `RecordReleaseSizeBaselineTask.kt`, the tolerance
constant in `AppGatesPlugin.kt`; failing fixtures in `SizeBaselineTest.kt`.

**What it cannot see.** The comparison is one-sided: a smaller artifact is never
a violation, so a sudden drop (for example, R8 removing something it should not)
goes unnoticed. The one drop it does catch is the degenerate one, a zero-byte or
absent artifact; any non-empty artifact, however much smaller, passes. The baseline was shown byte-comparable across reruns on one
machine only, never across machines and JDKs, which is why the gate carries an
explicit tolerance. The 1024-byte value is a judgment, not a measurement, and
the first cross-machine run is the first real test of it. If the gate fails on a
machine other than the one that recorded the baseline, treat that as a finding
about the tolerance and record it; do not widen the tolerance quietly to make a
build green. It sees total size, not what contributed to it.

## 7. Backup rules: `verify<Variant>BackupRules`

Concrete tasks today: `verifyDebugBackupRules` and `verifyReleaseBackupRules`.
One is registered per variant with no build-type selector, so a future flavour or
build type is covered automatically.

**What it enforces.** On every variant's merged manifest, `android:allowBackup`
is the literal `true` (kept explicit so the rules stay exercisable on a device),
and the data extraction rules and the legacy backup rules it references exclude
every documented domain with `path="."` and contain no `<include>` element. A
rule file that shadows another is checked as well, whether it sits in a resource
overlay or in a resource-qualified directory of the same resource root (an
`xml-<qualifier>` directory next to `xml`, which Android prefers over the
unqualified copy on the devices it matches). An unresolvable reference is itself a
violation.

**Command.** `./gradlew verifyDebugBackupRules verifyReleaseBackupRules`
(reached by `check`). The on-device companion is `scripts/verify-backup.sh
--serial emulator-<port>`, which needs an emulator you are willing to wipe and is
not run in CI.

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/BackupRulesCheck.kt`,
`VerifyBackupRulesTask.kt`; failing fixtures in `BackupRulesCheckTest.kt`; the
rules in `app/src/main/res/xml/data_extraction_rules.xml` and `backup_rules.xml`.

**What it cannot see.** It asserts what the rules say, not that the platform
honours them. `scripts/verify-backup.sh` closes part of that gap on a device:
a mandatory include-all positive control must restore its markers before the
real case is reported, and the real case then restores nothing. That proof was
measured on API 37 only, with marker files standing in for data, because no real
database or certificate directory exists yet. Backup behaviour on API 31 through
36 and on manufacturer builds is assumed, not shown. A never-launched app is in
the "stopped" state and `bmgr backupnow` refuses it, so any bmgr-based test of
this app must run `cmd package unstop` first. See "Device-to-device transfer is
UNVERIFIED" below for the part no proof exists for.

## 8. Dependency policy: `verifyDependencyPolicy`

**What it enforces.** Every shipping runtime classpath (each `:app` variant, and
both JVM modules) resolves only to reviewed dependencies. A telemetry, analytics,
crash-reporting, APM, attribution or remote-logging group is reported as
`DENIED`; any module that is neither denied nor on the reviewed allowlist is
`NOT ALLOWLISTED`. BouncyCastle and `:core:testing` are denied on every shipping
classpath, so a test-only helper cannot leak into the APK. The JVM modules are
held to the Kotlin standard library only.

**Command.** `./gradlew :app:verifyDependencyPolicy
:core:invoicing:verifyDependencyPolicy :core:testing:verifyDependencyPolicy`
(reached by `check`).

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/DependencyPolicy.kt`
(denylist and allowlists as reviewed lines), `VerifyDependencyPolicyTask.kt`
(reads `variant.runtimeConfiguration` through `resolutionResult.rootComponent`),
`AppGatesPlugin.kt`, `JvmBoundaryPlugin.kt`; failing fixtures in
`DependencyPolicyTest.kt`.

**What it cannot see.** The denylist is a blocklist of known group prefixes. A
telemetry library under a group nobody listed is caught only by the allowlist
half, and only until someone allowlists its group; an allowlisted library that
itself phones home passes. It reads the resolved dependency graph, so it cannot
see native libraries, vendored source, jars copied into the build, or code
reached by reflection. See "The no-telemetry invariant is a blocklist" below.

**Phase 4 changes.** The `:app` allowlist (`DependencyPolicy.APP_ALLOWED`) no longer carries the View stack
(`com.google.android.material` was dropped with appcompat) and now names the groups the Compose, Room, Navigation 3
and Hilt stack resolves to: `androidx`, `org.jetbrains`, the two single guava and errorprone modules, and, for Hilt,
`com.google.dagger` plus the annotation-only modules it pulls in (`javax.inject:javax.inject`,
`jakarta.inject:jakarta.inject-api`, `org.jspecify:jspecify`, `com.google.code.findbugs:jsr305`). Each is an exact
module or a reviewed group, never a prefix wider than needed. The bundled SQLite driver is **denied** on shipping
classpaths by three exact entries (`androidx.sqlite:sqlite-bundled`, `-bundled-jvm`, `-bundled-android`), owner decision
Q1: it carries native libraries for four desktop platforms and is allowed in test scope only. The entries are exact because
the rest of `androidx.sqlite` is the platform-backed driver and must stay allowed; denial wins over the `androidx`
prefix. The framework driver is what ships, which is also why Room behaviour that the bundled driver hides is measured
on the device matrix (section 14).

**Per-module profiles.** The JVM modules are judged by a profile chosen from the
project path (`DependencyPolicy.profileFor`). `:core:testing` is the only module
with its own profile: it may carry BouncyCastle (`bcpkix-jdk18on`,
`bcprov-jdk18on`), which mints its synthetic certificates. Its denied list is
derived from the shipping denylist by removing BouncyCastle, never re-typed, so a
future denylist entry is inherited automatically. Every other JVM module gets the
plain profile: the Kotlin standard library and no project dependency. The gate
scans `runtimeClasspath` only and deliberately not `testRuntimeClasspath`, which
is why xades4j can be a `testImplementation` dependency of `:core:invoicing`
without a policy change. The flip side is that this gate says nothing about
test-scope dependencies: their review happens when they are added (the table at
the end of this page), not here.

**Animal Sniffer on `:core:testing`.** The API 31 membership check (section 3)
runs on `:core:testing`'s main source as well, with BouncyCastle on its classpath,
and needed no ignore entry. That module never runs on a device, and the dependency
policy keeps it off every shipping classpath.

## 9. Merged-manifest policy: `verify<Variant>ManifestPolicy`

Concrete tasks today: `verifyDebugManifestPolicy` and `verifyReleaseManifestPolicy`.

**What it enforces.** Every variant's merged manifest declares only reviewed
permissions, exposes only reviewed exported components, and declares only
reviewed services. The reviewed lists are what the merged manifest carries today,
each with a written reason: three permissions (the signature-level
`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` that `androidx.core` injects,
`INTERNET` for the one clock-probe request to the SRI test host (D-05), and
`USE_BIOMETRIC`, which the platform prompt requires (D-08)); two exported components in every
variant (AndroidX's permission-guarded profile-install receiver and the launcher
`MainActivity`, which must be exported for the system to start it and declares only
the MAIN and LAUNCHER filter); and no services.

**Debug-only allowance and its one build-type selector (owner decision Q6).**
`ManifestPolicy.exportedComponentsFor(buildType)` adds `androidx.activity.ComponentActivity` (merged in by the Compose
`ui-test-manifest`, so UI tests can launch bare content) and `androidx.compose.ui.tooling.PreviewActivity` (merged in
by `ui-tooling`, so Android Studio can render `@Preview` functions) for the `debug` build type and for nothing
else. This is the only build-type selector in the gate; a release manifest that carries either component fails.

**Room's invalidation service is removed in the manifest, not allowlisted.** The app is single-process, so
`AndroidManifest.xml` removes `androidx.room3.MultiInstanceInvalidationService` with `tools:node="remove"`. The services
list therefore stays empty, and if the removal were lost the merged manifest would report a service.

**Command.** `./gradlew verifyDebugManifestPolicy verifyReleaseManifestPolicy`
(reached by `check`).

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/ManifestPolicy.kt`
(the reviewed lists, with their justification in comments),
`VerifyManifestPolicyTask.kt`; failing fixtures in `ManifestPolicyTest.kt`.

**What it cannot see.** It sees the merged manifest, not runtime behaviour: a
component that is declared and reviewed can still do something unreviewed. It cannot
tell that the `INTERNET` permission is used for one request only; that is a property of the
code, held by the host scan (section 10) and by `ProductionHostAbsenceTest` (section 19). It
does not judge whether an allowlisted entry is wise, only that a human added it.
It cannot see an intent that hands data to another app, which needs no
permission and appears nowhere in the manifest.

## 10. Release-dex URL hosts: `verifyReleaseUrlHosts`

**What it enforces.** Every `http` or `https` host that appears as a string in
the release APK's dex files is on the reviewed host list. Since Phase 4 the list holds
the SRI **test** host (`celcer.sri.gob.ec`), reached by the hub's device-clock check, and, since Phase 5, the SRI
public taxpayer-lookup host (`srienlinea.sri.gob.ec`), reached only from the customer form by one GET after the typed
RUC passed the local check digit (the lookup is a convenience, AGENTS.md section 6.1, and the host is on the list
because the lookup client carries it as one string literal). Neither is the production invoicing host: that host joins
only with the Phase 8 sign-off (SETUP-17), and a unit test proves the scan still reports it. The other additions are documentation or identifier strings inside libraries, never requested:
`goo.gle` (Compose feedback link), `issuetracker.google.com` (Room), `youtrack.jetbrains.com` (Kotlin reflection)
and `schemas.android.com` (the Android XML namespace URI AndroidX compares attributes against), each with its reason in
`UrlHostScan.kt`. Measured on the Phase 5 release at the end of plan 05-19 (2026-11-05), the scan printed exactly these
six hosts: `celcer.sri.gob.ec, goo.gle, issuetracker.google.com, schemas.android.com, srienlinea.sri.gob.ec,
youtrack.jetbrains.com`, and no production host (the only change from the Phase 4 measurement is the lookup host). The task prints the
host set it found and the residual-gap statement on every run, success or
failure, and fails if it read no dex file at all, or if the APK listing is
unreadable or names no APK. The host-list failure was observed in a canary drill
against a real build; the no-dex and listing branches are drilled only in unit
tests, against APKs built by the test.

**Command.** `./gradlew :app:verifyReleaseUrlHosts` (reached by `verifyRelease`,
not by `check`).

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/UrlHostScan.kt`
(the reviewed hosts and the `RESIDUAL_GAP` text as constants),
`VerifyReleaseUrlHostsTask.kt`; failing fixtures in `UrlHostScanTest.kt` and
`VerifyReleaseUrlHostsTaskTest.kt`.

**What it cannot see.** It sees only what R8 kept: a string R8 eliminated is
invisible, and a host that is only ever assembled at runtime from fragments is
invisible even when the class that assembles it is in the dex (a canary drill
showed both). It also cannot see reflection, a WebView, a native library, or an
allowlisted library that itself phones home. The scan is a byte-level search for
URL-shaped strings, not a dex parse and not a network monitor.

## 11. Privacy scan: `verifyPrivacyScan`

**What it enforces.** No git-tracked text file carries an identifier-shaped
string outside the synthetic allowlist. The shapes are a bounded 13-digit run
(RUC), a bounded 10-digit run (cédula), a bounded 49-digit run (access key), a
PEM `BEGIN` marker, a base64 run that starts like a DER-encoded PKCS#12, and an
email address. The allowlist holds one placeholder RUC and the `example.com`
domain. The placeholder must be structurally impossible as a real identifier: its
ten-digit base has to be one repeated digit, and the gate refuses an allowlist
entry that is not. A violation names the rule, the path and the line, never the
matched text, because a build log is itself a publication channel.

Independently of content, no git-tracked path may be a key-material file. A path
is refused by path, whatever the file contains, when the extension of its last
segment is one of `.p12`, `.pfx`, `.jks`, `.keystore`, `.pem` and `.key`, in any
letter case. The match is on the whole extension, never a substring, so `Keystore.kt`, a
`keystore/` directory, `p12-notes.md`, `layout.keyboard` and an extensionless
`monkey` pass. The rule runs over every path `git ls-files` returns, before the
binary skip and before the check that the file exists, so a tracked store that is
absent from the working tree still fails. It reports a line of the form
`PRIVACY keyMaterialFile <path>`. There is no allowlist: a violation is fixed by
removing the file from git.

**Command.** `./gradlew verifyPrivacyScan` (reached by `check`).

**Where the logic lives.** `build-logic/src/main/kotlin/easyfact/PrivacyScan.kt`
(rules, allowlist and the residual-gap statement), `VerifyPrivacyScanTask.kt`
(reads the file list from `git ls-files -z`, never from a directory walk, and
fails if that list is empty), `RepoGatesPlugin.kt`; failing fixtures in
`PrivacyScanTest.kt`. Key stores are refused by path before the binary skip is
reached. Binary files are skipped by extension (`jar`, `webp`, `png`, `pdf`,
`zip`, `keystore`) and every run prints how many it scanned, how many it skipped
and how many tracked paths the key-material rule checked.

**What it cannot see.** In the gate's own words, printed on every run:
"RESIDUAL GAP: this scan matches the shape of an identifier in git-tracked text files, and nothing else. It cannot see a value split across lines or concatenated at runtime, an identifier encoded in base64 or held inside a binary file (binary files are skipped and counted), a real name or address (which have no shape), anything in an untracked file, or anything committed to git history before this gate existed. Files with the extensions p12, pfx, jks, keystore, pem and key are refused by path whatever their content, but a key store or key renamed to any other extension is not seen by that rule. A green run is not proof that nothing private is published; review remains the control for what a shape cannot express."
A new file is not scanned until it is staged, because an untracked file is not in
`git ls-files`.

## 12. Schema gate: `XsdGate` in `:core:invoicing:test`

**What it enforces.** The document the writer produces, before signing, is valid
against the SRI's published `factura` 1.1.0 schema. Every error is collected,
not just the first. Three committed mutations of the writer's own output must fail
it, each with the expected schema error: swapped `ambiente` and `tipoEmision`, a
missing `ruc`, and a 48-digit access key.

**Command.** `./gradlew :core:invoicing:test` (reached by `check`); the tests are
`XsdGateTest`.

**Where the logic lives.** `core/invoicing/src/test/kotlin/.../verify/XsdGate.kt`.
The schema is vendored as
`core/invoicing/src/test/resources/xsd/factura_V1.1.0.xsd`, and its source,
retrieval date and SHA-256 are recorded beside it in `SCHEMA-PROVENANCE.md`. It
loads offline through a classpath resolver: external DTD access is disabled,
external schema access is limited to local files, and the parser refuses
`DOCTYPE`.

**Why the unsigned document.** The vendored revision declares no `ds:Signature`
inside `<factura>`, so a signed document can never be valid against it. A test
records that. The gate therefore validates the unsigned document, and the
signature is covered by the verifiers in section 13. The schema imports the W3C
XML-DSig schema without using any of its components. That file is not vendored,
and a test asserts that the unresolved import is the only warning, so a future
schema that starts using `ds:` fails loudly instead of validating less.

**What it cannot see.** Schema validity is necessary, not sufficient. It cannot
see whether the SRI will accept the document: business rules (totals, codes
against the tax catalogue, dates, the sequential) are not in the schema, and no
document from this project has been submitted. It cannot see the signature, and
it checks the vendored revision only: another published revision of the same file
does declare the signature element, and which one the SRI validates against is
an open question. The writer now enforces the schema's pattern and enumeration
facets on every string it writes, so a wrong fixed value (the RIMPE legend, the
withholding code) is a typed `InvalidFormat` failure at write time, before the gate
is ever reached. The gate still matters for structure (element order and nesting),
which the writer's facet checks do not judge. Redistribution
licensing of the vendored schema is unresolved and must be settled before the
first public release.

## 13. Signature verifiers in `:core:invoicing:test`

**What it enforces.** Signature output is checked by two verifiers that share no
code with the signer. The JDK's XML-DSig implementation (JSR-105) proves the
XML-DSig layer: the three references, the digests and the RSA signature. xades4j
proves the XAdES layer: it reports the document as XAdES-BES, which needs the
`QualifyingProperties` and the signing-certificate binding. One tamper matrix
drives both, so a mutation that one verifier misses and the other catches is
visible. With `etsi:SigningCertificate` removed, JSR-105 still accepts and xades4j
rejects, which is why both exist. A byte-identity test asserts that the
transmitted payload is the signed octets, with a re-serializing transport as its
committed failing fixture.

**Command.** `./gradlew :core:invoicing:test` (reached by `check`).

**Where the logic lives.** `core/invoicing/src/test/kotlin/.../verify/`
(`Jsr105Verifier.kt`, `Xades4jVerifier.kt`, `TamperMatrixTest.kt`) and
`.../transport/ByteIdentityTest.kt`. xades4j is `testImplementation` only (see
section 8); `javax.xml.crypto` is absent from Android, which is why this oracle
can live only in test source.

**The relaxation.** The JSR-105 verifier runs with
`org.jcp.xml.dsig.secureValidation` set to `false`, because the SRI mandates
`rsa-sha1` and the JDK's secure validation rejects it. The relaxation is confined
to that test-source verifier. Nothing in main source sets it.

**What it cannot see.** Both verifiers accept what the XML-DSig and XAdES
specifications accept. Neither is the SRI's verifier, so neither proves that the
SRI accepts the signature: certificate-dependent failures (the issuer-name
rendering, key usage, the RUC inside a real certificate, chain and OCSP checks)
need a real certificate against the test environment (see "Manual-only
verifications"). The certificates used are synthetic and self-issued. The
xades4j licence (LGPL, version undeclared in its POM) against this project's
GPLv3 is an open question.

## 14. Device matrix: `verifyDeviceMatrix`

**What it enforces.** Every instrumented test of `:app` passes on an API 31, an API 34 and an API 37 emulator
(no test class is selected: the group runs the whole `androidTest` source set; see "Phase 4 suites" below). The
golden-byte test (`app/src/androidTest/.../GoldenBytesSigningTest.kt`) is the original one: each loads a freshly minted PKCS#12 with
`KeyStore.getInstance("PKCS12")`, signs a fixed document with `XadesBesSigner` using a fixed
`IdSource` and signing time, and produces exactly the bytes the JVM produced for the same inputs.
It also compares the platform's issuer-name renderings with the JVM's, and requires that a wrong
password is refused for the right reason: a rejection case first opens its store with a control
password, so a refusal afterwards can only be the password (`IOException`, logged as
`outcome=password-refused-after-control-opened`). Below the level a store's encoding opens from, the
test asserts the encoding refusal instead (`outcome=encoding-refused-below-api-N`). The cases come
from a manifest the generator writes, not from a list in the test.

**Command.** `./gradlew :app:verifyDeviceMatrix` (not reached by `check`, see "How the gates run").
The first run downloads three arm64 system images, several gigabytes each.

**Where the logic lives.** `app/build.gradle.kts` (`android.testOptions.managedDevices`: devices
`api31`, `api34`, `api37`, group `matrix`), `AppGatesPlugin.kt` (the aggregate and the asset wiring),
`GenerateGoldenSigningAssetsTask.kt` and `GoldenAssetCheck.kt` (asset generation and its completeness
check, which also refuses a rejection case that could pass vacuously, see below), `VerifyDeviceMatrixResultsTask.kt` and `DeviceMatrixResults.kt` (the verdict), and
`core/testing/.../GoldenAssetGenerator.kt` (the cases). Failing fixtures: `DeviceMatrixResultsTest.kt`
and `GoldenAssetCheckTest.kt`.

**Why a verdict task.** The emulator task's exit code is not evidence that a test ran. The aggregate
reads the JUnit XML for every declared device and fails if a device left no result, ran zero tests,
skipped them all, or recorded a failure.

**Image source.** `aosp` (the plain "default" arm64 image) is tried first. If an `aosp` image cannot
be provisioned on the host, pass `-Peasyfact.deviceImageSource=google` to use the Google APIs images
and record the substitution; the matrix fails if neither provisions. The ATD images are not an
option: they do not serve API 31, 34 or 37.

**Provisioning caveat.** The three `api*Setup` tasks download concurrently, and a first run that
fetched all three images at once left the API 31 image half-extracted with a "complete" message and
then failed with `System image does not exist`. Installing that image once with `sdkmanager` made the
matrix run; if a first run fails this way, install the missing image first or run with
`--max-workers=1`.

**Per-API-level expectation: the AES PKCS#12 on API 31.** A case may declare the lowest API level
from which it is expected to open (`opensFromApi`, set in the case definition in
`GoldenAssetGenerator.kt` and written to the manifest; `GoldenAssetCheck` requires it for every
signing case and every rejection case). Below that level the test does not skip: it asserts the
refusal, an `IOException` whose cause chain names the MAC or key failure, so a platform that starts
opening the file fails the test. At or above it the case must open and produce the JVM's bytes. The
cases with a non-zero threshold are `p12-modern-aes` and `wrong-password-modern-aes`, both 34.

**Rejection cases and the control password.** A wrong password and an unreadable encoding both
surface as an `IOException`, so a rejection test that only expects an `IOException` can pass without
ever testing the password. Every rejection case therefore carries a control password (`controlPassword`
in the manifest) and the device opens the store with it before trying the wrong one; if the control
open fails, the test fails and names the API level and the case. `wrong-password` uses the legacy
encoding, which opens on API 31, 34 and 37, so even on the minimum level its refusal can only be the
password. `wrong-password-modern-aes` keeps the AES encoding covered from API 34. `GoldenAssetCheck`
fails the build, in `generateGoldenSigningAssets`, when a rejection case has no control password, no
encoding or no valid threshold (`MISSING`); when it claims to open from a lower level than a signing
case of the same encoding is measured to open from (`VACUOUS`); when no signing case measures its
encoding (`UNMEASURED`); or when no rejection case opens from API 0, so that the minimum level would
run none (`MISSING rejection case with opensFromApi 0`).

**Standing result (2026-10-27, Apple Silicon host, `aosp` images).** On API 31 the
PKCS#12 keystore cannot open the AES-256 / HmacSHA256 encoding that a current JDK or OpenSSL 3
writes: `load` throws `IOException: error constructing MAC: InvalidKeyException: No installed
provider supports this key: ...PKCS12Key`. That refusal is the expected, asserted outcome there. API 34
and 37 open it and produce the JVM's bytes. The legacy encoding opens on all three levels, and every
case that opens produced the JVM's bytes.

**Result (2026-10-28, `aosp` images, no image-source override).** One `:app:verifyDeviceMatrix` run on
three arm64 emulators, on results newer than a start marker taken after the results directory was
cleared. API 31, 34 and 37 each ran 8 instrumented tests (the seven golden cases and one
smoke test) with 0 failures, 0 errors and 0 skipped, and the golden-byte suite line reported 7 tests
with 0 failures, 0 errors and 0 skipped on each. The rejection cases logged: API 31
`wrong-password` `password-refused-after-control-opened` and `wrong-password-modern-aes`
`encoding-refused-below-api-34`; API 34 and 37 `password-refused-after-control-opened` for both.

**Result (2026-10-29, `aosp` images, no image-source override).** One `:app:verifyDeviceMatrix` run
after `ParserHardeningTest` was added, on results newer than a start marker. API 31, 34 and 37 each
ran 12 instrumented tests (one smoke test, the seven golden cases and the four parser-hardening
cases) with 0 failures, 0 errors and 0 skipped, and every `ParserHardeningTest` case passed on all
three levels. The golden-case outcomes are as in the 2026-10-28 result.

**Assumption for API 32 and 33.** They are not measured. The threshold is 34, the lowest level
measured to open the file, so 32 and 33 are treated as refusing like 31. If an emulator on either
level opens the file the test fails, and the threshold must be lowered after measuring it. The
matrix declares only API 31, 34 and 37, so this assumption is not exercised by default.

**What the limitation means for the app.** A `.p12` re-exported with a current tool can use the
AES encoding, and an API 31 device cannot open it, whatever the password. Handling a PKCS#12 the
device cannot open (rejecting it with a plain-language message, or re-encoding it) belongs to the
certificate import, not to this matrix, which only records and asserts the platform's behaviour.

**Parser hardening since Phase 3: `ParserHardeningTest`.** The same matrix also runs
`app/src/androidTest/.../ParserHardeningTest.kt`, which feeds the SRI response codec
(`SriResponseParser.parseAuthorization`) four synthetic payloads built at run time: a benign
authorization shaped like the technical sheet's sample (a CDATA comprobante and warning 60), which
must parse to an authorized summary with the comprobante bytes equal to the CDATA section as
received; a billion-laughs payload, refused as a document type declaration within ten seconds; a
payload with an external entity pointing at an `example.com` address, refused the same way without
the parser being reached; and a UTF-16 payload, refused as not UTF-8. Each case logs one line under
the `ParserHardening` tag with the API level and the outcome name, never content.

What it proves: the byte guard (`ResponseGuard`) refuses the hostile payloads on API 31, 34 and 37 as
it does on the JDK, and the JAXP SAX setup (the secure-processing feature in a guarded try, a
refusing entity resolver) does not throw on ART for a legitimate answer. Both hostile cases are
refused by the guard before any parser is created, so the refusing resolver and the
secure-processing switch are not exercised by a hostile input. The byte guard is the actual
XXE and entity-expansion control and depends on no parser feature, so this test is a portability
proof for the defence in depth, not a correctness dependency: the codec's behaviour is covered by
JVM tests in `:core:invoicing`, and a green `check` does not include this test (NFR-04).

What it cannot see: parser behaviour on any image outside the matrix (a vendor build, API 32 or 33,
a device with a replaced XML provider), and any JAXP feature the codec does not set, so it says
nothing about a feature name some other platform accepts or rejects. The "no network fetch" claim is
asserted through the refusal result, not through traffic observation. It is run when the codec's
parser setup or the guard changes, with the rest of the matrix, and a change to either that was
never run on the matrix must say so.

**Phase 4 suites (plan 04-15).** The matrix also runs, with no skips and no `Assume`: `AllocatorDeviceTest` (the sequence
allocator on the framework SQLite driver with `synchronous = FULL` and the TRUNCATE journal), `PinVaultDeviceTest` and
`VaultKeystoreDeviceTest` (the certificate vault and its Android Keystore keys on a phone without a lock screen, where the
PIN and ask-each-time paths exist), `Pkcs12ClassificationDeviceTest` (what `CertificateInspector` answers per API level
for each golden store and for a store whose MAC digest identifier is patched to an unassigned arc, logged under
`Pkcs12Classify`), `Phase4EndToEndDeviceTest` (the real app launches into the hub with the band; a golden store is checked
with a wrong password and then the right one, stored under a PIN, unlocked, tried with a wrong PIN, stored again as
ask-each-time and tried with a wrong and the right password; then this process's own logcat after a start marker must hold
none of the passwords, the PIN, a planted thirteen-digit number, or the base64 of the certificate, and no line under the
app's own tags may carry ten or more digits in a row), `BandOnEveryScreenDeviceTest` (the band is displayed and no other
node of the screen starts above it, on the hub, issuer form, certificate, sequentials and environment screens), and the Compose
component suites (`SetupHubScreenTest`, `CertificateScreenTest`, `IssuerFormScreenTest`, `SequentialsScreenTest`,
`CounterConfirmationScreenTest`, `SetupHubBandTest`). Tests that launch the activity run on a Hilt test graph
(`HiltTestRunner`) where `FakeNetworkModule` replaces the clock source, so no instrumented test can contact the SRI, and
`FakeDatabaseModule` replaces the database, so they never write into the installed app's data. The real
`EasyFactApp.onCreate`, and with it the startup tasks, does not run under `HiltTestApplication`; those are covered by their
own JVM tests, not by the matrix. Unlocking with the lock-screen credential or a biometric is not covered (the emulators have none, and
the system prompt cannot be driven): it stays manual, see "Manual-only verifications".

**Result (2026-11-04, `aosp` images, no image-source override; plan 04-15).** The first run over the Phase 4 suites found
real faults, each fixed and re-run: on API 37 every test that used a Compose rule failed with
`NoSuchMethodException: android.hardware.input.InputManager.getInstance` from Espresso 3.5.1 (fixed by moving Espresso to
3.7.0, test scope); on API 31 `p12-modern-aes` and `wrong-password-modern-aes` were classified `WrongPassword` because the
platform's refusal is an `IOException` with no cause whose message starts with `error constructing MAC`, the same shape as a
wrong password on Android (fixed in `Pkcs12FailureClassifier`, which now recognises that fixed prefix; the message is still
never stored, logged or returned); and five device tests written without a device had wrong expectations (text matched as a
whole, a 40 dp button measured by layout where its touch target is 48 dp, a date named twice, a band compared with its own
ancestors, a toggle looked up through the merged tree). The final run reported `api31: 73 tests, 0 failures, 0 errors, 0
skipped`, the same for `api34` and `api37`, and `Device matrix passed on 3 devices`. Classification, as logged:
API 31 `p12-modern-aes` and `wrong-password-modern-aes` `UnsupportedFormat`, every other store as expected; API 34 and 37
`p12-modern-aes` `Ok` and `wrong-password-modern-aes` `WrongPassword`; the patched store `UnsupportedFormat` on all three. The
vault keys were measured at security level `SOFTWARE` on all three emulators.

**What it cannot see.** It proves byte equality and password refusal for seven synthetic certificates (five signing cases and two rejection cases) on three emulators on an
Apple Silicon host, signed through the platform's software PKCS#12 and RSA providers. It says nothing
about a real certificate authority's files, a hardware-backed key, a physical device's vendor
provider, an x86 emulator, or any API level between and beyond the three. The keys are derived from
fixed seeds so the expected output is reproducible; they are synthetic and protect nothing. The golden
assets live under `app/build/`, are added to the instrumented-test APK only, and are never tracked.

## 15. Writer facet parity: `FacturaFacetParityTest` in `:core:invoicing:test`

**What it enforces.** The writer copies the schema's facets by hand and never reads
the schema, so this test is the only thing that ties the two together. Every length,
occurrence, decimal, pattern and enumeration facet in the writer's table (`maxLength`,
`minLength`, `maxOccurs`, `totalDigits`, `fractionDigits`, `minInclusive` and the
other numeric bounds, `pattern` and `enumeration`) must equal the vendored `factura`
1.1.0 schema, and the kind of every entry (container, text, decimal) must agree with
the schema's. Pattern strings are compared byte for byte and as an ordered list, since
several patterns on one restriction are alternatives. The writer enforces the same
pattern and enumeration facets on every string it writes and reports a violation as
`InvalidFormat`, which never carries the offending value. Every text element must be
bounded by a maximum length, a pattern or an enumeration; the one named exemption is
the `version` attribute of the root element, whose schema type is unbounded.

Two further checks protect the pattern language. A regex-dialect guard fails the build
if the schema ever uses a construct whose meaning differs between XML Schema and the
regex engines the writer runs on (character-class escapes such as `\d`, class
subtraction, nested or intersected classes, anchors, a dot outside a class, extended
groups, lazy or possessive quantifiers), so a future schema revision cannot silently
change what a pattern means. And every value of every writer catalogue (document
types, environments, emission types, buyer identification types and tax codes) must
satisfy its element's patterns, so a catalogue can never name a value the schema would
then reject. A facet the schema reader does not understand makes the reader fail
loudly rather than being half-read, which is a deliberate stop and not a pass. Coverage holds in both
directions: a schema path with no facet fails, and a facet whose path the schema lacks
fails, against an explicit not-modelled list. That list is empty, because every
element and attribute of the vendored revision is modelled, and a test asserts it
stays empty. A document that carries every schema element must pass the schema gate
in section 12. Decimal values are judged as written, after the half-up rounding the
serialization applies, so a carry from rounding can push a value over `totalDigits`;
boundary values are cross-checked against the schema gate in both directions, so the
writer's digit counting cannot diverge from the validator's.

**Command.** `./gradlew :core:invoicing:test` (reached by `check`).

**Where the logic lives.** The table is `FacturaWriter.FACETS` in
`core/invoicing/src/main/kotlin/.../factura/`. The comparison is a pure function in
`FacturaFacetParityTest`, beside the test-source `SchemaModel` that reads the schema
as data. The test carries committed failing fixtures (a wrong `maxLength`, `minLength`,
`maxOccurs` and `totalDigits`, a stray guard on a decimal facet, a missing facet, a
misspelt path, a drifted pattern, a truncated enumeration and a reordered pattern list),
each of which the comparison must report.
`FacturaDecimalFacetTest` holds the boundary, rounding and ordering cases and walks a
document carrying every element to check that each decimal is written with exactly its
`fractionDigits`. `FacturaSchemaCoverageTest` writes the every-element document and
validates it with the schema gate.

**What it cannot see.** It compares the writer with the vendored revision only, so a
different published revision is invisible to it. The writer mirrors the schema, not
business sense: a value the schema allows but the business would not (a negative
total discount, whose schema type states no lower bound) is written.

## 16. Catalogue strings completeness: `CatalogueStringsTest` in `:app:testDebugUnitTest`

**What it enforces.** Every `CatalogueEntry` of `:core:invoicing` (every SRI code from the technical
sheet, the two unknown-message entries and every engine refusal and warning) has a non-blank
`<string>` in `app/src/main/res/values/strings.xml`, named by the entry's `resourceName`, and no
`catalogue_`-prefixed string is left without an entry (a key stranded by a rename or removal). The file
must exist at the module-relative path, hold exactly one string per entry plus `app_name`, keep
`app_name` unchanged, and keep the two format-sensitive entries well-formed: the unrecognised-token
warning carries its token as the single `%1$s` argument, and the sequence-assigned note is a
statement with no format argument and no question. The three zero-value warnings must ask a question,
since they ask the user to confirm.

**Command.** `./gradlew :app:testDebugUnitTest --tests '*CatalogueStringsTest'`, reached by
`./gradlew check`.

**Where the logic lives.** `app/src/test/java/com/neoterux/easyfact/catalogue/CatalogueStringsTest.kt`.
The checking is `missingOrBlank(required, stringsXml)`, a pure function over bytes that parses with
the JDK's `DocumentBuilderFactory` (test scope only; nothing from it reaches the app). It is a plain
JVM test on purpose: Robolectric would be a new dependency needing the owner's approval and would run
the JDK parser anyway. The entry list is read from `CatalogueEntry.entries`, so a new entry fails the
test until its string is added; completeness on the `:core:invoicing` side is a compile error, because
the error-to-entry mappings are `when` expressions with no `else`.

**Failing fixtures.** The same file carries synthetic documents the checkers must reject: one with a
missing key and a blank key (reported in input order), an empty element, and an empty `<resources/>`;
and one holding stale `catalogue_` keys beside an unprefixed one, for `unclaimedCatalogueKeys`.
The working directory is asserted too: a run that does not start in the `:app` module directory fails
with the expected path instead of passing on an absent file.

**What it cannot see.** Wording quality and the "usted" register: whether a sentence is plain, correct
Spanish and consistent with the entry's next action is review-only. It cannot see strings for UI that
is not in the catalogue yet, a string outside the `catalogue_` prefix that exists but is never shown (an
unreferenced string is only a lint warning), AAPT escaping mistakes (those fail `assembleDebug`, not this test), or a locale other
than the default; the default locale is Spanish (Ecuador) and no other is provided.

**Phase 4 strings live elsewhere.** The strings of each Phase 4 feature are in `strings_<feature>.xml` beside
`strings.xml` (`strings_issuer`, `strings_certificate`, `strings_vault`, `strings_sequentials`, `strings_readiness`,
`strings_setup`), checked by `SetupStringsTest` (section 17). `CatalogueStringsTest` still counts `strings.xml`
exactly (one string per catalogue entry plus `app_name`), so a feature string added to `strings.xml` fails it:
that file is the error catalogue's and nothing else's.

## 17. Feature strings: `SetupStringsTest` in `:app:testDebugUnitTest`

**What it enforces.** Over every `strings*.xml` file in `app/src/main/res/values`: no blank `<string>` and no blank
plural item (`BLANK <file>:<name>`), no name defined twice across the files, plurals included (`DUPLICATE <name>`,
`DUPLICATE plurals <name>`), and no `catalogue_`-prefixed key outside `strings.xml` (`CATALOGUE KEY OUTSIDE strings.xml <name>`).
The em dash of the test-environment band string is pinned.

**Command.** `./gradlew :app:testDebugUnitTest --tests '*SetupStringsTest'`, reached by `./gradlew check`.

**Where the logic lives.** `app/src/test/java/com/neoterux/easyfact/resources/SetupStringsTest.kt`; `problems` is a pure function over
bytes, proven to fail on synthetic input, and the real directory is asserted to exist so a changed working directory
fails loudly.

**What it cannot see.** Whether a string is correct Spanish, in the "usted" register, or plain enough for the target
user (review only); a string that exists and is never used; a string used with the wrong format arguments (AAPT and lint
catch some); a locale other than the default. It judges names and blankness, not meaning.

## 18. No direct logcat in shipping source: `NoDirectLogcatTest` in `:app:testDebugUnitTest`

**What it enforces.** Outside comment lines, the platform log class appears only in `core/log/AndroidLogSink.kt`, and
`println(`, `printStackTrace(`, `System.out`, `System.err` and `Timber` appear nowhere in `app/src/main` (the sink
included). Every other log route therefore goes through `Logger`, which redacts every message and reduces every
throwable to class names and frames (DIAG-04).

**Command.** `./gradlew :app:testDebugUnitTest --tests '*NoDirectLogcatTest'`, reached by `./gradlew check`.

**Where the logic lives.** `app/src/test/java/com/neoterux/easyfact/core/log/NoDirectLogcatTest.kt` (`violations` is pure; each rule is proven red on a
synthetic source, and the real tree is asserted non-empty). Redaction itself is `Redactor` and `RedactorTest`.

**What it cannot see.** A log call reached by reflection, through a library, or through a wrapper that is not named in the
rules; text that `Logger` is handed and that no rule recognises as secret (the redactor masks runs of ten digits or more and
blob-sized base64 or hex, and says nothing about a six-digit PIN or a password, which must simply never be passed to it).
What actually reaches logcat on a device is measured by `Phase4EndToEndDeviceTest` on the matrix (section 14), not here. Test
source is outside the scan by design.

## 19. Production host absent from shipping source: `ProductionHostAbsenceTest` in `:app:testDebugUnitTest`

**What it enforces.** The production SRI host appears nowhere in `app/src/main` or `core/invoicing/src/main`, comments
included, so no build before the Phase 8 sign-off can name it (D-25, threat T-04-20). The test host is never taken for the
production host, and a longer name that merely ends the same way is not either. The host is assembled at run time, so this file does
not contain it.

**Command.** `./gradlew :app:testDebugUnitTest --tests '*ProductionHostAbsenceTest'`, reached by `./gradlew check`.

**Where the logic lives.** `app/src/test/java/com/neoterux/easyfact/data/remote/ProductionHostAbsenceTest.kt`. It complements
`verifyReleaseUrlHosts` (section 10), which sees the built dex.

**What it cannot see.** A host assembled at run time from fragments, a host in a resource file or in a module other than the two scanned, or
one that reaches the app through a library. The dex scan has the same blind spots, so together they are a blocklist, not proof.

## 20. Redacted `toString()` of the app's identity-holding types: `RedactionTest` in `:app:testDebugUnitTest`

**What it enforces.** Each type on an explicit list (the issuer and vault entities, the issuer form fields and state,
the certificate summary, overview, entry option and UI state, the vault state and its error variants, the unlock secrets, the setup hub
and sequentials states, and the prefill offer; since Phase 5 also the customer, template, invoice-draft and worklist entities, the customer,
template and draft domain models, the taxpayer-lookup record, the document summary and every UI state or row model that holds customer or
document data) is built with a planted RUC, holder or customer name, email address, amount, password, PIN and byte array in every field,
and its `toString()` must contain none of them, nor the bytes as text or as numbers. At least 78 types must be listed, and the test
names the Phase 5 types the plan promised, so removing one fails the test instead of shrinking the list.

**Command.** `./gradlew :app:testDebugUnitTest --tests '*RedactionTest'`, reached by `./gradlew check`.

**Where the logic lives.** `app/src/test/java/com/neoterux/easyfact/core/log/RedactionTest.kt`; the engine's equivalent is
`mapping/RedactionTest.kt` in `:core:invoicing`.

**What it cannot see.** A type that is not on the list: adding an identity-holding type to the app means adding it
to the list by hand, and nothing finds it for you. It checks `toString()` only, not `equals`, a debugger, a data-class `copy` printed field by
field, or a value a caller formats itself and hands to `Logger` (the redactor masks long digit runs and blobs only).

## Device-to-device transfer is UNVERIFIED

Nothing in this repository proves that device-to-device transfer excludes app
data. The research restore did not materialise even under an include-all positive
control, and only API 37 was tested, so there is no known automated or reliable
manual proof, and this is recorded as UNVERIFIED rather than passed.

What ships is the structural assertion: a default-deny `<device-transfer>` block
with no `<include>`, checked against every variant's merged manifest by
`verify<Variant>BackupRules` (section 7). Alongside it, the `bmgr` cloud-backup
probe in `scripts/verify-backup.sh` was proven in both directions (control
restores, real case does not). Behaviour on API 31 through 36 and on manufacturer
builds is assumed, and one smoke run per supported major Android version is owed
before the first release. A structural pass must not be read as a device-transfer
pass.

Two further protections do not depend on the rule files and are the contract for
the persistence work: the certificate directory belongs under
`Context.getNoBackupFilesDir()` (whose exclusion the platform guarantees
independently of the rules; AGENTS.md section 6.4), and the startup invariant
that compares the next sequential with the highest issued document is the second
line of defence against a stale restore.

## The no-telemetry invariant is a blocklist, not a proof of absence

Three layers narrow the gap: the dependency policy (section 8), the
merged-manifest policy (section 9) and the release-dex host scan (section 10).
They narrow it and do not close it. None of them can see a URL assembled at
runtime from parts, a host reached through reflection, a WebView, a native
library, or an allowlisted library that itself phones home. The text printed by
`verifyReleaseUrlHosts` is the same statement, in the same words, kept as a code
constant so it cannot drift from the code that reports the result.

The final assurance is runtime, and it is manual: capture the app's traffic on a
real device during a complete issue flow and confirm only allowlisted hosts
appear. That traffic capture is owed before the production-release gate, and
nothing built so far substitutes for it. Do not record the telemetry invariant as
proven on the strength of these gates.

## Manual-only verifications

These are not covered by CI and must not be mistaken for things it covers. The last four arrived with the
certificate vault (Phase 4); none of them is resolved by the synthetic device matrix.

| Behaviour | Why it is manual |
| --- | --- |
| The platform honours the backup rules | Needs a running emulator and `bmgr`; Gradle cannot exercise the backup framework. Run `scripts/verify-backup.sh --serial emulator-<port>` against a throwaway emulator. Measured on API 37 only. |
| Device-to-device transfer excludes app data | UNVERIFIED, see above. No known proof exists. |
| No egress to a non-allowlisted host at runtime | A blocklist is not a proof; needs a traffic capture on a real device during a full issue flow, before the production-release gate. |
| Legitimacy of the two Animal Sniffer Maven coordinates | The package-legitimacy tooling covers npm, PyPI and crates, not Maven. The coordinates and their licences were checked against Maven Central and the published POMs by an automated session, not by a maintainer, so a maintainer should re-audit them. The signature data provenance (section 3) is separate and still open. |
| The BiometricPrompt and lock-screen unlock of the certificate | The matrix emulators have no lock screen (research Q8: setting one through `locksettings` is unproven), and a test cannot drive the system prompt. The device-credential path is manual; the PIN and ask-each-time paths run on the matrix. |
| A real CA-issued `.p12` imports, is found and unlocks | The synthetic golden stores are minted here. A real file's entries, issuer names and RUC extension can differ, and the file and its password must never reach an agent or the repository. Owner-run on the owner's own phone (register item 23). |
| StrongBox and TEE behaviour of imported keys on real phones | Emulators have a software Keystore. Which security level a real phone gives the vault keys is only logged (`Vault` / `VaultKeys` tags), never asserted. Register item 22, lab run. |
| PBMAC1-protected PKCS#12 on Android API 31 to 37 | Not measurable without a store that a real tool wrote and a device per level (research Q7); the classifier's answer is proven on the JVM and, for the legacy and AES encodings, on the matrix. Register item 22, lab run. |
| The SRI accepts this project's signature | Needs the repository owner's real certificate and a submission to the `celcer` test environment. It cannot be automated and must never run in CI. The probe (`CelcerProbeTest`) is inert unless configured to point at a file outside the tree. It has not been run; its status and the element set it will submit are recorded in `docs/sri-electronic-invoicing.md` section 6. |

## Raising the size baseline

The number moves only through:

```bash
./gradlew :app:recordReleaseSizeBaseline -Preason="<why the size changed>"
```

The task refuses to run without a non-blank `-Preason`, rewrites
`app/size-baseline.properties` atomically, and appends a dated history line that
records the old and new sizes and the reason. Editing the file by hand is a
defect: the history exists so that every move is explained. Expect the number to
change when the UI stack is replaced, and re-measure it at the production-release
gate.

## Adding a dependency, a permission or a host

Each of these fails its gate until a human adds it to the relevant list, and
that is the intended friction: it is where the AGENTS.md section 2.4 review
happens.

| You are adding | It fails | Add it to |
| --- | --- | --- |
| a library from a new group | `verifyDependencyPolicy` (`NOT ALLOWLISTED`) | `DependencyPolicy.APP_ALLOWED`, after the dependency review. A library from an already-allowed group needs no list entry, only the catalog line and the same review: `org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0` joined the shipping classpath under the existing `org.jetbrains` allowance after owner review of the coordinate (Phase 5, D-28; same version ref as `kotlinx-serialization-core`) |
| a permission | `verify<Variant>ManifestPolicy` | `ManifestPolicy.PERMISSIONS`, with a comment saying why |
| an exported component | `verify<Variant>ManifestPolicy` | `ManifestPolicy.EXPORTED_COMPONENTS`, with a comment saying why |
| a service | `verify<Variant>ManifestPolicy` | `ManifestPolicy.SERVICES`, and prefer not to |
| a network host | `verifyReleaseUrlHosts` | `UrlHostScan.ALLOWED_HOSTS`, when the feature lands and not before |
| a test-only library | nothing (test classpaths are not scanned, section 8) | the version catalog, after the same dependency review. Current test-scope entries: `com.googlecode.xades4j:xades4j:2.4.1` (`:core:invoicing` `testImplementation`, the second signature verifier); `androidx.sqlite:sqlite-bundled-jvm:2.7.1` (`:app` `testImplementation`, the host-JVM driver for the Room tests; denied on every shipping classpath, owner decision Q1); `com.google.dagger:hilt-android-testing:2.60.1` (`:app` `androidTestImplementation`, so device tests can replace the network and database bindings) |
| a library for `:core:testing` | `verifyDependencyPolicy` on `:core:testing` | `DependencyPolicy.TESTING_ALLOWED`. Current entries: `org.bouncycastle:bcpkix-jdk18on:1.86` and `org.bouncycastle:bcprov-jdk18on:1.86` (`implementation` of `:core:testing`, denied on every shipping classpath) |

All of these files are under `build-logic/src/main/kotlin/easyfact/`. A
denylisted group is never added to an allowlist to get a build through; the
denylist is a product invariant, and trimming it is not a fix.

## Canary drills

Every gate here has a committed failing fixture in `build-logic`'s unit tests and
was observed failing on the real tree before it was trusted. A gate added later
without both is not evidence: a boundary check that cannot fail is a documented
anti-pattern. When you add or change a gate, make it fail on purpose against the
real files, record the failure output, revert, and confirm it is green again.
